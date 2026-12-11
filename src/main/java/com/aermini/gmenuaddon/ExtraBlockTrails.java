package com.aermini.gmenuaddon;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

final class ExtraBlockTrails implements Listener {
    private static final int LIFETIME = 20;
    private static final int RANGE = 32;
    private static final class Layer {
        final UUID owner;
        final Material material;
        final byte data;
        final long expires;

        Layer(UUID owner, Material material, byte data, long expires) {
            this.owner = owner;
            this.material = material;
            this.data = data;
            this.expires = expires;
        }
    }

    private static final class Overlay {
        final Block block;
        final Location location;
        final Map<UUID, Layer> layers = new LinkedHashMap<>();
        final Map<UUID, Layer> shown = new HashMap<>();
        Material original;
        byte originalData;

        Overlay(Block block) {
            this.block = block;
            location = block.getLocation();
        }

        @SuppressWarnings("deprecation")
        void syncBase() {
            Material type = block.getType();
            byte data = block.getData();
            // A real edit wins immediately (including replacing a full block with a partial one).
            if (type != original || data != originalData) layers.clear();
            original = type;
            originalData = data;
        }

        @SuppressWarnings("deprecation")
        void refresh() {
            World world = location.getWorld();
            int chunkX = block.getX() >> 4, chunkZ = block.getZ() >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                shown.clear();
                layers.clear();
                return;
            }
            syncBase();
            for (Player viewer : world.getPlayers()) {
                UUID id = viewer.getUniqueId();
                Layer previous = shown.get(id);
                Location eye = viewer.getLocation();
                double dx = eye.getX() - (block.getX() + 0.5);
                double dy = eye.getY() - (block.getY() + 1.0);
                double dz = eye.getZ() - (block.getZ() + 0.5);
                Layer next = null;
                if (dx * dx + dy * dy + dz * dz <= RANGE * RANGE) {
                    // The latest step visible to this observer wins.
                    for (Layer layer : layers.values()) {
                        Player owner = Bukkit.getPlayer(layer.owner);
                        if (owner != null && owner.getWorld() == world && viewer.canSee(owner)) next = layer;
                    }
                }
                if (previous == null && next == null) continue;
                if (!LegacyTrailBlocks.INSTANCE.watching(viewer, world, chunkX, chunkZ)) {
                    shown.remove(id);
                } else if (next == null) {
                    viewer.sendBlockChange(location, block.getType(), block.getData());
                    LegacyTrailBlocks.INSTANCE.restoreTile(viewer, block);
                    shown.remove(id);
                } else if (next != previous) {
                    viewer.sendBlockChange(location, next.material, next.data);
                    shown.put(id, next);
                }
            }
        }
    }

    private final JavaPlugin plugin;
    private final Map<Block, Overlay> active = new HashMap<>();
    private BukkitTask timer;
    private long tick;

    ExtraBlockTrails(JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    static Block support(Location feet) {
        World world = feet.getWorld();
        double top = Math.rint(feet.getY());
        if (Math.abs(feet.getY() - top) > 0.001 || top < 1 || top > world.getMaxHeight()) return null;
        int x = feet.getBlockX(), z = feet.getBlockZ();
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return null;
        // One layer of snow, rails and pressure plates can leave the player's Y at the
        // underlying block's exact top. Do not paint through the covering block.
        if (top < world.getMaxHeight() && coversFloor(world.getBlockAt(x, (int) top, z).getType())) return null;
        Block block = world.getBlockAt(x, (int) top - 1, z);
        // Neighbour-sensitive collision shapes (stairs, fences) must not load a bordering chunk.
        if ((x & 15) == 0 && !world.isChunkLoaded((x >> 4) - 1, z >> 4)
                || (x & 15) == 15 && !world.isChunkLoaded((x >> 4) + 1, z >> 4)
                || (z & 15) == 0 && !world.isChunkLoaded(x >> 4, (z >> 4) - 1)
                || (z & 15) == 15 && !world.isChunkLoaded(x >> 4, (z >> 4) + 1)) return null;
        return LegacyTrailBlocks.INSTANCE.fullCube(block) ? block : null;
    }

    private static boolean coversFloor(Material material) {
        switch (material) {
            case CARPET:
            case SNOW:
            case STONE_PLATE:
            case WOOD_PLATE:
            case IRON_PLATE:
            case GOLD_PLATE:
            case RAILS:
            case POWERED_RAIL:
            case DETECTOR_RAIL:
            case ACTIVATOR_RAIL:
            case REDSTONE_WIRE:
            case TRIPWIRE:
                return true;
            default:
                return material.isSolid();
        }
    }

    void step(Player wearer, Block block, Material material, byte data) {
        if (block == null || block.getWorld() != wearer.getWorld()) return;
        Overlay overlay = active.computeIfAbsent(block, Overlay::new);
        overlay.syncBase();
        UUID owner = wearer.getUniqueId();
        overlay.layers.remove(owner);
        overlay.layers.put(owner, new Layer(owner, material, data, tick + LIFETIME));
        overlay.refresh();
        if (timer == null) timer = Bukkit.getScheduler().runTaskTimer(plugin, this::advance, 1, 1);
    }

    private void advance() {
        tick++;
        Iterator<Overlay> iterator = active.values().iterator();
        while (iterator.hasNext()) {
            Overlay overlay = iterator.next();
            overlay.layers.values().removeIf(layer -> layer.expires <= tick);
            overlay.refresh();
            if (overlay.layers.isEmpty()) iterator.remove();
        }
        stopIfEmpty();
    }

    private void leave(Player player) {
        UUID uuid = player.getUniqueId();
        Iterator<Overlay> iterator = active.values().iterator();
        while (iterator.hasNext()) {
            Overlay overlay = iterator.next();
            overlay.shown.remove(uuid);
            if (overlay.layers.remove(uuid) != null) overlay.refresh();
            if (overlay.layers.isEmpty()) iterator.remove();
        }
        stopIfEmpty();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        leave(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        leave(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        active.values().removeIf(overlay -> overlay.location.getWorld() == event.getWorld());
        stopIfEmpty();
    }

    private void stopIfEmpty() {
        if (active.isEmpty() && timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    void close() {
        for (Overlay overlay : active.values()) {
            overlay.layers.clear();
            overlay.refresh();
        }
        active.clear();
        stopIfEmpty();
        HandlerList.unregisterAll(this);
    }
}
