package com.aermini.gmenuaddon;

import java.util.List;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

enum AngelWings {
    BUTTERFLY(Effect.COLOURED_DUST, 1, 105 / 255f, 180 / 255f, 1),
    REDSTONE(Effect.COLOURED_DUST, 1, 0, 0, 1),
    FLAME(Effect.FLAME, 0, 0, 0, 0);

    // Both the fill and the outline of the native Archangel wings use the variant's particle.
    private static final String[] WINGS = {
            "...#.........#...",
            "..###.......###..",
            "..####.....####..",
            ".#######.#######.",
            ".###############.",
            ".###############.",
            ".###############.",
            ".###############.",
            "#######.#.#######",
            "#####.#...#.#####",
            "####.........####",
            ".#.#.........#.#.",
            ".#..............."
    };
    private static final double SPACING = 0.2;

    private final Effect particle;
    private final float red;
    private final float green;
    private final float blue;
    private final float speed;

    AngelWings(Effect particle, float red, float green, float blue, float speed) {
        this.particle = particle;
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.speed = speed;
    }

    @SuppressWarnings("deprecation")
    void draw(Location feet, List<Player> viewers) {
        if (viewers.isEmpty()) return;
        float yaw = feet.getYaw();
        // Match Archangel's rotation and its float-rounded back vector at this world position.
        double angle = -((yaw + 180f) / 60f) + (yaw < -180f ? 3.25 : 2.985);
        double acrossX = Math.cos(angle);
        double acrossZ = -Math.sin(angle);
        double facing = Math.toRadians(yaw + 90f);
        double forwardX = (float) (feet.getX() + 0.75 * Math.cos(facing)) - feet.getX();
        double forwardZ = (float) (feet.getZ() + 0.75 * Math.sin(facing)) - feet.getZ();
        double centerColumn = (WINGS[0].length() - 1) / 2.0;
        Location point = feet.clone();
        for (int row = 0; row < WINGS.length; row++) {
            double depth = -0.2 - row / 20.0;
            point.setY(feet.getY() + 2.4 - row * SPACING);
            for (int col = 0; col < WINGS[row].length(); col++) {
                if (WINGS[row].charAt(col) != '#') continue;
                double side = (col - centerColumn) * SPACING;
                point.setX(feet.getX() + side * acrossX + depth * forwardX);
                point.setZ(feet.getZ() + side * acrossZ + depth * forwardZ);
                for (Player viewer : viewers) {
                    for (int copy = 0; copy < 3; copy++) {
                        viewer.spigot().playEffect(point, particle, 0, 0, red, green, blue, speed, 0, 48);
                    }
                }
            }
        }
    }
}
