package com.aermini.gmenuaddon;

import java.util.HashSet;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

final class PetNames implements Listener {
    private final JavaPlugin plugin;
    private NativeGadgets gadgets;
    private final Set<UUID> owners = new HashSet<>();
    private final Set<Entity> spawned = new HashSet<>();
    private boolean queued;
    private boolean closed;
    private final boolean nativeSpawnEvent;
    private final BukkitTask refresh;

    PetNames(JavaPlugin plugin, NativeGadgets gadgets) {
        this.plugin = plugin;
        reload(gadgets);
        nativeSpawnEvent = registerNativeSpawn();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        // Native renames and some follow/teleport paths have no common event on Free and Premium.
        // Recheck just the active pets. The entity's metadata is only sent when its name changed.
        refresh = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> owners.removeIf(id -> !apply(plugin.getServer().getPlayer(id))), 20L, 20L);
    }

    private boolean registerNativeSpawn() {
        ClassLoader loader = plugin.getServer().getPluginManager().getPlugin("GadgetsMenu").getClass().getClassLoader();
        try {
            Class<? extends Event> eventType = Class.forName(
                    "com.yapzhenyie.GadgetsMenu.api.event.pets.PetPreSpawnEvent", false, loader).asSubclass(Event.class);
            Method owner = eventType.getMethod("getPlayer");
            plugin.getServer().getPluginManager().registerEvent(eventType, this, EventPriority.MONITOR,
                    (listener, event) -> {
                        try {
                            Player player = (Player) owner.invoke(event);
                            plugin.getServer().getScheduler().runTask(plugin, () -> {
                                if (apply(player)) owners.add(player.getUniqueId());
                            });
                        } catch (ReflectiveOperationException e) {
                            throw new EventException(e);
                        }
                    }, plugin);
            return true;
        } catch (ClassNotFoundException e) {
            return false; // Free spawns ordinary Bukkit creatures and has no PetPreSpawnEvent.
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("Missing GadgetsMenu pet owner accessor", e);
        }
    }

    void reload(NativeGadgets gadgets) {
        this.gadgets = gadgets;
        owners.clear();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (apply(player)) owners.add(player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (nativeSpawnEvent || event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) return;
        spawned.add(event.getEntity());
        // GadgetsMenu attaches the pet marker and publishes getCurrentPet() after Bukkit spawns it.
        if (!queued) {
            queued = true;
            plugin.getServer().getScheduler().runTask(plugin, this::findSpawnedPets);
        }
    }

    private void findSpawnedPets() {
        queued = false;
        for (Entity entity : spawned) {
            if (!entity.hasMetadata("GadgetsMenu-Pet") || !entity.isValid()) continue;
            for (Player player : entity.getWorld().getPlayers()) {
                if (entity.hasMetadata(player.getName()) && gadgets.applyPetName(player, name(player), entity)) {
                    owners.add(player.getUniqueId());
                    break;
                }
            }
        }
        spawned.clear();
    }

    private boolean apply(Player player) {
        if (closed || player == null || !player.isOnline()) return false;
        return gadgets.applyPetName(player, name(player), null);
    }

    private String name(Player owner) {
        String template = plugin.getConfig().getString("petname", "&b{player} pet");
        return Items.color(template.replace("{player}", owner.getName()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        owners.remove(event.getPlayer().getUniqueId());
    }

    void close() {
        closed = true;
        refresh.cancel();
        HandlerList.unregisterAll(this);
        owners.clear();
        spawned.clear();
    }
}
