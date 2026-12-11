package com.aermini.gmenuaddon;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.material.MaterialData;

final class ExtraFootprints {
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    ExtraFootprints(YamlConfiguration definitions) {
        for (String id : definitions.getKeys(false)) {
            ConfigurationSection section = definitions.getConfigurationSection(id);
            if (section != null) entries.put(id, new Entry(id, section));
        }
    }

    Collection<Entry> entries() {
        return Collections.unmodifiableCollection(entries.values());
    }

    Entry get(String id) {
        return entries.get(id);
    }

    static final class Entry {
        final String id;
        final String name;
        final String permission;
        private final int page;
        private final int position;
        private final ItemStack icon;
        private final List<MaterialData> palette = new ArrayList<>();

        private Entry(String id, ConfigurationSection section) {
            this.id = id;
            name = section.getString("name", id);
            permission = section.getString("permission", "").trim();
            if (permission.isEmpty()) throw new IllegalArgumentException("extra/foot.yml: missing permission for " + id);
            page = section.getInt("shop.page");
            position = section.getInt("shop.position");
            icon = Items.icon(section, new ItemStack(Material.PAPER));
            for (String blockName : section.getStringList("palette.materials")) {
                Material block = Material.matchMaterial(blockName);
                if (block == null) throw new IllegalArgumentException("extra/foot.yml: unknown block " + blockName + " for " + id);
                addBlock(block, 0);
            }
            for (int data : section.getIntegerList("palette.data")) addBlock(icon.getType(), data);
            if (palette.isEmpty()) addBlock(icon.getType(), icon.getDurability());
        }

        @SuppressWarnings("deprecation")
        private void addBlock(Material type, int data) {
            if (!type.isBlock() || type == Material.AIR || data < 0 || data > 15) {
                throw new IllegalArgumentException("extra/foot.yml: invalid footprint block " + type + ":" + data + " for " + id);
            }
            palette.add(new MaterialData(type, (byte) data));
        }

        long shopIndex(int pageSize) {
            return page > 0 && position > 0 && position <= pageSize ? (page - 1L) * pageSize + position - 1 : -1;
        }

        MaterialData sample() {
            return palette.get(ThreadLocalRandom.current().nextInt(palette.size())).clone();
        }

        ItemStack menuIcon(boolean owned, ConfigurationSection style) {
            String status = style == null ? "" : style.getString(owned ? "locked" : "unlocked", "");
            List<String> lore = status.isEmpty() ? Collections.emptyList() : Collections.singletonList(status);
            return Items.label(icon, name, lore);
        }
    }
}
