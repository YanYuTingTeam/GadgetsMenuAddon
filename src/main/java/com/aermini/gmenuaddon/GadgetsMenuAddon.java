package com.aermini.gmenuaddon;

import com.aermini.gmenuaddon.nms.NmsVersion;
import org.bukkit.plugin.java.JavaPlugin;

public final class GadgetsMenuAddon extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().info("NMS " + NmsVersion.detect(getServer()));
        saveDefaultConfig();
    }
}
