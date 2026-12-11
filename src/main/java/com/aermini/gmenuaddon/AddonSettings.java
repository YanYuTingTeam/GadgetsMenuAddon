package com.aermini.gmenuaddon;

import java.io.File;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** Reads a complete set before replacing the configuration used by open menus and players. */
final class AddonSettings {
    final YamlConfiguration config;
    final YamlConfiguration gui;
    final YamlConfiguration messages;
    final YamlConfiguration database;
    final YamlConfiguration extraFoot;
    final Map<String, YamlConfiguration> globals;
    final Map<String, YamlConfiguration> categories;

    AddonSettings(File directory, boolean withShop) throws IOException {
        gui = read(new File(directory, "gui.yml"));
        messages = read(new File(directory, "messages.yml"));
        database = read(new File(directory, "database.yml"));
        globals = readDirectory(new File(directory, "global"));
        if (!withShop) {
            config = new YamlConfiguration();
            extraFoot = new YamlConfiguration();
            categories = Collections.emptyMap();
            return;
        }
        config = read(new File(directory, "config.yml"));
        // Keep the same fallback for missing shop settings as JavaPlugin.getConfig().
        try (InputStream resource = AddonSettings.class.getResourceAsStream("/config.yml")) {
            if (resource != null) {
                config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(resource, StandardCharsets.UTF_8)));
            }
        }
        extraFoot = read(new File(directory, "extra/foot.yml"));
        categories = readDirectory(new File(directory, "gadgetsmenu"));
        if (!config.isConfigurationSection("intro") || Items.slots(config, "items.slots", 54).isEmpty()) {
            throw new IOException("config.yml 需要配置 intro 和有效的 items.slots");
        }
    }

    // Existing installations predate the admin command. Append only its missing keys on upgrade,
    // keeping comments, translations and explicitly empty values in the administrator's file.
    static void upgradeMessages(File directory) throws IOException {
        File file = new File(directory, "messages.yml");
        if (!file.isFile()) return;
        YamlConfiguration current = read(file);
        StringBuilder additions = new StringBuilder();
        try (BufferedReader defaults = new BufferedReader(new InputStreamReader(
                AddonSettings.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = defaults.readLine()) != null) {
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String key = line.substring(0, colon);
                if ((key.startsWith("reload-") || key.equals("no-permission")) && !current.contains(key)) {
                    additions.append(line).append('\n');
                }
            }
        }
        if (additions.length() == 0) return;
        appendConfiguration(file.toPath(), additions.toString());
    }

    static void upgradeGlobalEffects(File directory) throws IOException {
        upgradeEffects(directory, "global/head.yml", item -> item.isString("native-particle"));
        upgradeEffects(directory, "global/gadget.yml",
                item -> Arrays.asList("qq", "dyyj", "666", "ydd").contains(item.getName()));
        upgradeEffects(directory, "global/foot.yml", item -> true);
    }

    static void upgradeExtraFoot(File directory) throws IOException {
        File file = new File(directory, "extra/foot.yml");
        YamlConfiguration current = read(file);
        if (current.getInt("config-version") >= 2) return;
        try (InputStreamReader reader = new InputStreamReader(
                AddonSettings.class.getResourceAsStream("/extra/foot.yml"), StandardCharsets.UTF_8)) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
            // Fill missing fields inside existing entries as well (the original example has no shop section).
            for (String path : defaults.getKeys(true)) {
                if (!defaults.isConfigurationSection(path) && !current.contains(path)) current.set(path, defaults.get(path));
            }
            current.set("config-version", 2);
            writeConfiguration(file.toPath(), current.saveToString());
        }
    }

    private static void upgradeEffects(File directory, String resource,
                                       Predicate<ConfigurationSection> added) throws IOException {
        File file = new File(directory, resource);
        if (!file.isFile()) return;
        YamlConfiguration current = read(file);
        if (current.getInt("config-version") >= 2) return;
        YamlConfiguration additions = new YamlConfiguration();
        try (InputStreamReader reader = new InputStreamReader(
                AddonSettings.class.getResourceAsStream("/" + resource), StandardCharsets.UTF_8)) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
            for (String key : defaults.getKeys(false)) {
                ConfigurationSection item = defaults.getConfigurationSection(key);
                if (item != null && added.test(item) && !current.contains(key)) {
                    for (String field : item.getKeys(true)) {
                        String path = key + "." + field;
                        if (!defaults.isConfigurationSection(path)) additions.set(path, defaults.get(path));
                    }
                }
            }
        }
        additions.set("config-version", 2);
        appendConfiguration(file.toPath(), additions.saveToString());
    }

    // Append missing defaults atomically, preserving the administrator's text and comments.
    private static void appendConfiguration(Path path, String additions) throws IOException {
        String original = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        writeConfiguration(path, original + (original.endsWith("\n") ? "" : "\n") + additions);
    }

    private static void writeConfiguration(Path path, String contents) throws IOException {
        Path tmp = Files.createTempFile(path.getParent(), "upgrade-", ".tmp");
        try {
            Files.write(tmp, contents.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Map<String, YamlConfiguration> readDirectory(File directory) throws IOException {
        File[] files = directory.listFiles(file -> file.isFile()
                && file.getName().toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) throw new IOException("无法读取目录 " + directory);
        Arrays.sort(files, Comparator.comparing(File::getName));
        Map<String, YamlConfiguration> result = new LinkedHashMap<>();
        for (File file : files) {
            String name = file.getName();
            result.put(name.substring(0, name.length() - 4).toLowerCase(Locale.ROOT), read(file));
        }
        return result;
    }

    private static YamlConfiguration read(File file) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (InvalidConfigurationException e) {
            throw new IOException("YAML 格式错误：" + file, e);
        }
        return yaml;
    }
}
