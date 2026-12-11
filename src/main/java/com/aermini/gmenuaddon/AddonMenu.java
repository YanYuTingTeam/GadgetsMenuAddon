package com.aermini.gmenuaddon;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class AddonMenu implements InventoryHolder {
    private final Inventory inventory;
    private final boolean translatedPotions;
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private boolean clickQueued;

    AddonMenu(Player viewer, int size, String title) {
        translatedPotions = MenuPotions.usesModernClient(viewer);
        String label = Items.color(title);
        // The supported legacy servers limit inventory titles to 32 UTF-16 units.
        if (label.length() > 32) {
            label = label.substring(0, 32);
            char last = label.charAt(label.length() - 1);
            if (last == '§' || Character.isHighSurrogate(last)) label = label.substring(0, 31);
        }
        inventory = Bukkit.createInventory(this, size, label);
    }

    void set(int slot, ItemStack icon, Runnable click) {
        set(slot, icon, false, click);
    }

    void set(int slot, ItemStack icon, boolean selected, Runnable click) {
        if (slot < 0 || slot >= inventory.getSize()) return;
        inventory.setItem(slot, Items.menuIcon(icon, selected, translatedPotions));
        if (click == null) actions.remove(slot);
        else actions.put(slot, click);
    }

    void open(Player player) {
        player.openInventory(inventory);
    }

    boolean isOpenFor(Player player) {
        return player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == this;
    }

    void closeIfOpen(Player player) {
        if (isOpenFor(player)) player.closeInventory();
    }

    void click(Player player, int slot, GadgetsMenuAddon plugin) {
        Runnable action = actions.get(slot);
        if (action == null || clickQueued) return;
        clickQueued = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            clickQueued = false;
            if (isOpenFor(player)) {
                action.run();
            }
        });
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
