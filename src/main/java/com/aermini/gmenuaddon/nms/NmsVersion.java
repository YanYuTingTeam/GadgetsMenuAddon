package com.aermini.gmenuaddon.nms;

import org.bukkit.Server;

public enum NmsVersion {
    V1_8_R3,
    V1_12_R1,
    UNKNOWN;

    public static NmsVersion detect(Server server) {
        for (Class<?> type = server.getClass(); type != null; type = type.getSuperclass()) {
            switch (type.getName()) {
                case "org.bukkit.craftbukkit.v1_8_R3.CraftServer":
                    return V1_8_R3;
                case "org.bukkit.craftbukkit.v1_12_R1.CraftServer":
                    return V1_12_R1;
            }
        }
        return UNKNOWN;
    }
}
