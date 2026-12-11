package com.aermini.gmenuaddon;

import java.util.List;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

final class GadgetParticles {
    private GadgetParticles() {}

    static void dust(List<Player> viewers, Location point, int rgb) {
        for (Player viewer : viewers) dust(viewer, point, rgb);
    }

    @SuppressWarnings("deprecation")
    static void dust(Player viewer, Location point, int rgb) {
        // Legacy clients treat a zero red component as the default red dust.
        float red = Math.max(0.001F, ((rgb >> 16) & 255) / 255F);
        float green = ((rgb >> 8) & 255) / 255F;
        float blue = (rgb & 255) / 255F;
        viewer.spigot().playEffect(point, Effect.COLOURED_DUST, 0, 0, red, green, blue, 1F, 0, 32);
    }
}
