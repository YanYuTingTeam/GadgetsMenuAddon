package com.aermini.gmenuaddon;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.ItemMeta;

final class Items {
    private Items() {}

    static String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    static ItemStack icon(ConfigurationSection section, ItemStack fallback) {
        ItemStack result = fallback == null ? new ItemStack(Material.PAPER) : fallback.clone();
        if (section == null) return result;
        ConfigurationSection nested = section.getConfigurationSection("item");
        if (nested != null) return icon(nested, result);
        String id = section.getString("material", section.getString("item", ""));
        if (!id.isEmpty()) {
            String materialName = id.toUpperCase(Locale.ROOT);
            // Legacy Bukkit uses different names for these configured materials.
            if ("REDSTONE_TORCH".equals(materialName)) materialName = "REDSTONE_TORCH_ON";
            if ("ENCHANTING_TABLE".equals(materialName)) materialName = "ENCHANTMENT_TABLE";
            if ("DRY".equals(materialName) || "DYE".equals(materialName)) materialName = "INK_SACK";
            Material material = Material.matchMaterial(materialName);
            if (material != null && material != Material.AIR) result = new ItemStack(material);
        }
        if (section.contains("data")) result.setDurability((short) section.getInt("data"));
        return result;
    }

    static ItemStack shopIcon(ItemStack normal, boolean owned, ConfigurationSection style) {
        ConfigurationSection replacement = owned || style == null ? null : style.getConfigurationSection("unlocked");
        return replacement == null ? normal : icon(replacement, normal);
    }

    static ItemStack menuIcon(ItemStack icon, boolean selected, boolean translatedPotions) {
        if (icon == null) return null;
        String type = icon.getType().name();
        boolean potion = type.equals("POTION") || type.equals("SPLASH_POTION") || type.equals("LINGERING_POTION");
        if (!potion && !selected) return icon;
        ItemStack result = icon.clone();
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return result;
        if (potion) {
            meta.addItemFlags(ItemFlag.HIDE_POTION_EFFECTS);
            if (!selected) {
                for (Enchantment enchantment : meta.getEnchants().keySet()) meta.removeEnchant(enchantment);
            }
        }
        if (selected && !meta.hasEnchants()) {
            meta.addEnchant(Enchantment.LUCK, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        result.setItemMeta(meta);
        return potion ? MenuPotions.display(result, selected, translatedPotions) : result;
    }

    static ItemStack label(ItemStack icon, String name, List<String> lore) {
        ItemStack result = icon.clone();
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return result;
        hideBannerPatterns(meta);
        if (name != null) meta.setDisplayName(color(name));
        if (lore != null) {
            List<String> colored = new ArrayList<>(lore.size());
            for (String line : lore) colored.add(color(line));
            meta.setLore(colored);
        }
        result.setItemMeta(meta);
        return result;
    }

    static void hideBannerPatterns(ItemMeta meta) {
        // Legacy clients use this flag for the banner's generated pattern tooltip.
        if (meta instanceof BannerMeta) meta.addItemFlags(ItemFlag.HIDE_POTION_EFFECTS);
    }

    static List<Integer> slots(ConfigurationSection section, String key, int size) {
        Set<Integer> unique = new LinkedHashSet<>();
        if (section != null) {
            for (int slot : section.getIntegerList(key)) {
                if (slot >= 0 && slot < size) unique.add(slot);
            }
        }
        return new ArrayList<>(unique);
    }
}
