package com.aermini.gmenuaddon;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.material.MaterialData;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;

/** The extra block-footprint slot is independent of all particle and native cosmetics. */
final class ExtraTrailEquipment implements Listener {
    private final JavaPlugin plugin;
    private final CosmeticStateStore store;
    private final ExtraBlockTrails blocks;
    private final Map<UUID, String> selected = new HashMap<>();
    private final Map<UUID, PendingLoad> loading = new HashMap<>();
    private long nextWarning;
    private ExtraFootprints definitions;
    private ConfigurationSection style;
    private ConfigurationSection messages;

    private static final class PendingLoad {
        AddonMenu menu;
        final Map<Integer, ExtraFootprints.Entry> buttons = new HashMap<>();
    }

    ExtraTrailEquipment(JavaPlugin plugin, CosmeticStateStore store) {
        this.plugin = plugin;
        this.store = store;
        blocks = new ExtraBlockTrails(plugin);
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    void reload(ExtraFootprints definitions, AddonSettings settings) {
        this.definitions = definitions;
        style = settings.config.getConfigurationSection("items.extra");
        messages = settings.messages;
    }

    Iterable<ExtraFootprints.Entry> entries() {
        return definitions.entries();
    }

    private void select(UUID player, String id) {
        if (id == null) selected.remove(player);
        else selected.put(player, id);
    }

    void setButton(AddonMenu menu, int slot, Player player, ExtraFootprints.Entry entry) {
        PendingLoad pending = loading.get(player.getUniqueId());
        if (pending != null) {
            if (pending.menu != menu) {
                pending.menu = menu;
                pending.buttons.clear();
            }
            pending.buttons.put(slot, entry);
        }
        boolean owned = player.hasPermission(entry.permission);
        boolean equipped = owned && entry.id.equals(selected.get(player.getUniqueId()));
        menu.set(slot, entry.menuIcon(owned, style), equipped, () -> {
            if (definitions.get(entry.id) != entry || !player.hasPermission(entry.permission)) return;
            boolean remove = entry.id.equals(selected.get(player.getUniqueId()));
            change(player, remove ? null : entry.id);
            if (!remove) GameMessages.send(messages, player, "use", entry.name, "");
            menu.closeIfOpen(player);
        });
    }

    void reset(Player player) {
        change(player, null);
    }

    private void change(Player player, String id) {
        UUID uuid = player.getUniqueId();
        loading.remove(uuid);
        select(uuid, id);
        store.save(uuid, CosmeticStateStore.EXTRA_FOOT_SLOT, id).whenComplete((unused, failure) -> {
            if (failure != null) plugin.getLogger().log(Level.SEVERE, "Could not save EXTRA footprint for " + uuid, failure);
        });
    }

    void restoreOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) restore(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        restore(event.getPlayer());
    }

    private void restore(Player player) {
        UUID uuid = player.getUniqueId();
        PendingLoad request = new PendingLoad();
        loading.put(uuid, request);
        load(uuid, request);
    }

    private void load(UUID uuid, PendingLoad request) {
        if (loading.get(uuid) != request) return;
        store.loadExtraFoot(uuid).whenComplete((id, failure) -> {
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (loading.get(uuid) != request) return;
                    if (failure != null) {
                        long now = System.currentTimeMillis();
                        if (now >= nextWarning) {
                            nextWarning = now + 30000;
                            plugin.getLogger().log(Level.WARNING, "EXTRA footwear restoration failed; retrying", failure);
                        }
                        Bukkit.getScheduler().runTaskLater(plugin, () -> load(uuid, request), 600L);
                        return;
                    }
                    loading.remove(uuid);
                    select(uuid, id);
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null && request.menu != null && request.menu.isOpenFor(player)) {
                        request.buttons.forEach((slot, entry) -> setButton(request.menu, slot, player, entry));
                    }
                });
            } catch (IllegalPluginAccessException disabled) {
                if (plugin.isEnabled()) throw disabled;
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        loading.remove(uuid);
        selected.remove(uuid);
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        ExtraFootprints.Entry entry = definitions.get(selected.get(player.getUniqueId()));
        if (entry == null || player.isDead() || player.isInsideVehicle() || player.isFlying()
                || player.getGameMode() == GameMode.SPECTATOR || !player.hasPermission(entry.permission)) return;
        Location from = event.getFrom(), to = event.getTo();
        if (to == null || to.getWorld() != from.getWorld()) return;
        // Walking within the same block, or turning on it, must not refresh its one-second timer.
        if (from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ() && from.getY() == to.getY()) return;
        Block floor = ExtraBlockTrails.support(to);
        if (floor == null || floor.equals(ExtraBlockTrails.support(from))) return;
        MaterialData surface = entry.sample();
        blocks.step(player, floor, surface.getItemType(), surface.getData());
    }

    void close() {
        loading.clear();
        selected.clear();
        HandlerList.unregisterAll(this);
        blocks.close();
    }
}
