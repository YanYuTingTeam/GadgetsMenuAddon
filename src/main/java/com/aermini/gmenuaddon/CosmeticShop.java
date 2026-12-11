package com.aermini.gmenuaddon;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.bukkit.ChatColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

final class CosmeticShop {
    private static final int SIZE = 54;
    private final GadgetsMenuAddon plugin;
    private final YamlConfiguration config;
    private final NativeGadgets nativeMenu;
    private final GlobalCosmetics global;
    private final ExtraTrailEquipment extraTrails;
    private final ShopPurchases purchases;
    private final YamlConfiguration messages;
    private final Map<String, YamlConfiguration> categories = new LinkedHashMap<>();
    private final Map<String, Map<String, NativeGadgets.Entry>> byCategory = new LinkedHashMap<>();
    private final Map<String, ConfigurationSection> levels = new LinkedHashMap<>();
    private final List<Integer> slots;

    CosmeticShop(GadgetsMenuAddon plugin, NativeGadgets nativeMenu, GlobalCosmetics global,
                 ExtraTrailEquipment extraTrails, ShopPurchases purchases, AddonSettings settings) {
        this.plugin = plugin;
        this.nativeMenu = nativeMenu;
        this.global = global;
        this.extraTrails = extraTrails;
        this.purchases = purchases;
        this.config = settings.config;
        this.messages = settings.messages;
        for (NativeGadgets.Entry entry : nativeMenu.entries()) {
            byCategory.computeIfAbsent(entry.category.toLowerCase(Locale.ROOT), key -> new LinkedHashMap<>())
                    .put(entry.id, entry);
        }
        ConfigurationSection intro = config.getConfigurationSection("intro");
        for (String key : intro.getKeys(false)) {
            if (Arrays.asList("close", "reset", "toprev", "tomain", "tonext", "glass").contains(key)) continue;
            categories.put(key, settings.categories.get(key.toLowerCase(Locale.ROOT)));
        }
        ConfigurationSection configLevels = config.getConfigurationSection("items.levels");
        if (configLevels != null) for (String key : configLevels.getKeys(false)) {
            ConfigurationSection level = configLevels.getConfigurationSection(key);
            if (level != null) levels.put(level.getString("gadgetsid", "").toLowerCase(Locale.ROOT), level);
        }
        slots = Items.slots(config, "items.slots", SIZE);
    }

    void open(Player player) {
        show(player, null, 0);
    }

    private interface ShopItem {
        void render(AddonMenu menu, int slot);
    }

    private void show(Player player, String filter, int requestedPage) {
        List<ShopItem> inOrder = new ArrayList<>();
        TreeMap<Long, ShopItem> placed = new TreeMap<>();
        YamlConfiguration selected = categories.get(filter);
        Map<String, NativeGadgets.Entry> available = byCategory.get(filter);
        if (selected != null && available != null) {
            for (String id : selected.getKeys(false)) {
                NativeGadgets.Entry entry = available.get(id);
                if (entry == null) continue;
                ConfigurationSection settings = selected.getConfigurationSection(id);
                String name = displayName(entry, settings);
                inOrder.add((menu, slot) -> nativeButton(menu, slot, player, entry, settings, name));
            }
        }
        ConfigurationSection style = config.getConfigurationSection("items.global");
        for (String group : Arrays.asList("hat", "foot", "head", "gadget", "cloak")) {
            if (!shopCategory(group).equals(filter)) continue;
            for (GlobalCosmetics.Entry entry : global.entries(group)) {
                ShopItem item = (menu, slot) -> global.setButton(menu, slot, player, entry, style);
                long index = entry.shopIndex(slots.size());
                if (index < 0 || placed.putIfAbsent(index, item) != null) inOrder.add(item);
            }
        }
        if ("particles".equals(filter)) {
            for (ExtraFootprints.Entry entry : extraTrails.entries()) {
                ShopItem item = (menu, slot) -> extraTrails.setButton(menu, slot, player, entry);
                long index = entry.shopIndex(slots.size());
                if (index < 0 || placed.putIfAbsent(index, item) != null) inOrder.add(item);
            }
        }
        long index = 0;
        for (ShopItem item : inOrder) {
            while (placed.containsKey(index)) index++;
            placed.put(index++, item);
        }
        int last = placed.isEmpty() ? 0 : (int) (placed.lastKey() / slots.size());
        int page = Math.max(0, Math.min(requestedPage, last));
        AddonMenu menu = new AddonMenu(player, SIZE, config.getString("title", "道具商城"));
        ConfigurationSection intro = config.getConfigurationSection("intro");
        ConfigurationSection glass = intro.getConfigurationSection("glass");
        if (glass != null) {
            ItemStack pane = controlIcon(glass, null);
            for (int slot : Items.slots(glass, "slots", SIZE)) {
                if (!slots.contains(slot)) menu.set(slot, pane, null);
            }
        }
        for (int i = 0; i < slots.size(); i++) {
            ShopItem item = placed.get((long) page * slots.size() + i);
            if (item != null) item.render(menu, slots.get(i));
        }
        for (String category : categories.keySet()) {
            ConfigurationSection section = intro.getConfigurationSection(category);
            if (section == null) continue;
            ItemStack icon = controlIcon(section, nativeMenu.categoryIcon(category));
            boolean selectedCategory = category.equals(filter);
            if (selectedCategory) icon.addUnsafeEnchantment(Enchantment.LUCK, 1);
            menu.set(section.getInt("slot", -1), icon, selectedCategory, () -> show(player, category, 0));
        }
        button(menu, intro, "close", null, player::closeInventory);
        button(menu, intro, "reset", null, () -> {
            nativeMenu.reset(player);
            global.reset(player);
            extraTrails.reset(player);
            GameMessages.send(messages, player, "cancel", "", "");
            menu.closeIfOpen(player);
        });
        button(menu, intro, "tomain", null, () -> open(player));
        button(menu, intro, "toprev", null, page > 0 ? () -> show(player, filter, page - 1) : null);
        button(menu, intro, "tonext", null, page < last ? () -> show(player, filter, page + 1) : null);
        menu.open(player);
    }

    private static String shopCategory(String group) {
        switch (group) {
            case "hat": return "hats";
            case "cloak": return "cloaks";
            case "foot":
            case "head": return "particles";
            default: return "gadgets";
        }
    }

    private void nativeButton(AddonMenu menu, int slot, Player player, NativeGadgets.Entry entry,
                              ConfigurationSection settings, String name) {
        String permission = settings == null ? entry.permission : settings.getString("permission", entry.permission);
        boolean owned = owns(player, entry, permission);
        boolean equipped = nativeMenu.isEquipped(player, entry);
        String rarity = settings == null ? entry.rarity : settings.getString("rarity", entry.rarity);
        ConfigurationSection level = levels.get(rarity.toLowerCase(Locale.ROOT));
        String color = level == null ? "" : level.getString("color", "");
        String label = level == null ? rarity : level.getString("name", rarity);
        String status = config.getString("items.status." + (owned ? "unlocked" : "locked"), "");
        String state = state(player, settings, owned, equipped);
        String eco = priceText(settings);
        List<String> details = config.getStringList("items.tryresult.gadgetsmenu." + state);
        List<String> lore = new ArrayList<>();
        List<String> template;
        if (settings != null && settings.isList("lore")) template = settings.getStringList("lore");
        else if (config.isList("items.gadgetsmenu.lore")) template = config.getStringList("items.gadgetsmenu.lore");
        else template = entry.lore(player, owned);
        for (String line : template) {
            if (line.equals("{description}")) {
                lore.addAll(entry.lore(player, owned));
                continue;
            }
            List<String> lines = line.contains("{tryresult}") ? details : Collections.singletonList("");
            for (String detail : lines) lore.add(line.replace("{tryresult}", detail)
                    .replace("{status}", status).replace("{levelcolor}", color)
                    .replace("{level}", color + label).replace("{eco}", eco).replace("{name}", name));
        }
        String title = config.getString("items.gadgetsmenu.name", "{levelcolor}{name}")
                .replace("{levelcolor}", color).replace("{level}", label).replace("{name}", name);
        ItemStack normal = Items.icon(settings, entry.icon());
        ItemStack icon = Items.shopIcon(normal, owned, config.getConfigurationSection("items.gadgetsmenu"));
        menu.set(slot, Items.label(icon, title, lore), equipped, () -> {
            if (owns(player, entry, permission)) {
                if (nativeMenu.isEquipped(player, entry)) {
                    nativeMenu.unequip(player, entry);
                    if (nativeMenu.isEquipped(player, entry)) return;
                } else {
                    if (!nativeMenu.equip(player, entry)) return;
                    GameMessages.send(messages, player, "use", name, color);
                }
                menu.closeIfOpen(player);
            } else if (ShopPurchases.hasPrice(settings)) {
                Consumer<ShopPurchases.Result> feedback = result -> {
                    if (result == ShopPurchases.Result.SUCCESS && player.isOnline()) {
                        plugin.sendMessage(player, "successbuy", name, color);
                        menu.closeIfOpen(player);
                    } else if (result == ShopPurchases.Result.ALREADY_OWNED && menu.isOpenFor(player)) {
                        nativeButton(menu, slot, player, entry, settings, name);
                    }
                };
                ShopPurchases.Result result = purchases.buy(player, settings, permission, feedback);
                feedback.accept(result);
            }
        });
    }

    private boolean owns(Player player, NativeGadgets.Entry entry, String permission) {
        return permission.equalsIgnoreCase(entry.permission) ? nativeMenu.owns(player, entry) : player.hasPermission(permission);
    }

    private String state(Player player, ConfigurationSection settings, boolean owned, boolean equipped) {
        if (owned) return equipped ? "alreadyuse" : "canuse";
        if (settings == null) return "cannot";
        if (ShopPurchases.hasPrice(settings)) return purchases.canAfford(player, settings) ? "success" : "failed";
        if (settings.getBoolean("get.sign")) return "cannot-sign";
        if (settings.getBoolean("get.level")) return "cannot-level";
        return "cannot";
    }

    private String priceText(ConfigurationSection settings) {
        if (settings == null) return "";
        String vault = settings.getString("price.vault", "");
        String amount = settings.getString("price.amount", "");
        return config.getString("items.eco." + vault, "{price} " + vault).replace("{price}", amount);
    }

    private static String displayName(NativeGadgets.Entry entry, ConfigurationSection settings) {
        String configured = settings == null ? entry.name : settings.getString("name", entry.name);
        return ChatColor.stripColor(Items.color(configured)).trim();
    }

    private static ItemStack controlIcon(ConfigurationSection config, ItemStack fallback) {
        return Items.label(Items.icon(config, fallback), config.getString("name"),
                config.contains("lore") ? config.getStringList("lore") : null);
    }

    private static void button(AddonMenu menu, ConfigurationSection parent, String key, ItemStack fallback, Runnable action) {
        ConfigurationSection section = parent.getConfigurationSection(key);
        if (section != null) menu.set(section.getInt("slot", -1), controlIcon(section, fallback), action);
    }
}
