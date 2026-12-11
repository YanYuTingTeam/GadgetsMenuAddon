package com.aermini.gmenuaddon;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

final class GameMessages {
    private GameMessages() {}

    static void send(ConfigurationSection messages, CommandSender recipient, String key, String name, String levelColor) {
        if (!messages.isString(key)) return;
        String text = Items.color(messages.getString(key).replace("{player}", recipient.getName())
                .replace("{name}", name).replace("{levelcolor}", levelColor));
        if (!ChatColor.stripColor(text).trim().isEmpty()) recipient.sendMessage(text);
    }
}
