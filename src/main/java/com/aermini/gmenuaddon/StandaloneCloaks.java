package com.aermini.gmenuaddon;

import java.util.List;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Built-in frames for servers that run GLOBAL cosmetics without the native shop. */
final class StandaloneCloaks {
    private static final String[] CAPE = {
            "#####", "#####", "#####", "#####", "#####", "#####", "#####"
    };
    private static final String[] BAT = {
            "....................",
            "....................",
            "....................",
            ".....#.......#......",
            "....###.....###.....",
            "...#####.#.#####....",
            "..###############...",
            "..###############...",
            ".#..###########..#..",
            ".....#########......",
            ".....#.#####.#......",
            "....#...#.#...#.....",
            "........#.#........."
    };

    static void hero(Player wearer) {
        Location feet = wearer.getLocation();
        List<Player> viewers = ClassicCloaks.wingViewers(null, wearer, feet);
        grid(feet, viewers, CAPE, 2, 1.3, 20, Effect.COLOURED_DUST);
        emit(viewers, feet, Effect.CLOUD, 0.18f, 0.1f, 0.18f, 0, 5);
    }

    static void bat(Player wearer) {
        Location feet = wearer.getLocation();
        List<Player> viewers = ClassicCloaks.wingViewers(null, wearer, feet);
        grid(feet, viewers, BAT, 9, 2.8, 18, Effect.PARTICLE_SMOKE);
    }

    static final class Mystical implements Runnable {
        private static final int PERIOD = 30;
        private final Player wearer;
        private int frame;

        Mystical(Player wearer) {
            this.wearer = wearer;
        }

        @Override public void run() {
            Location feet = wearer.getLocation();
            List<Player> viewers = ClassicCloaks.wingViewers(null, wearer, feet);
            // Two counter-rotating pairs weave between five pairs of heights.
            if (frame <= 6) {
                orbit(feet, viewers, frame, 1, 0.5);
                orbit(feet, viewers, frame, 3, 1.3);
            } else if (frame <= 12) {
                orbit(feet, viewers, frame, 0, 1.3);
                orbit(feet, viewers, frame, 0, 1.8);
            } else if (frame <= 18) {
                orbit(feet, viewers, frame, 0, 1.5);
                orbit(feet, viewers, frame, 0, 1.0);
            } else if (frame <= 24) {
                orbit(feet, viewers, frame, 0, 1.0);
                orbit(feet, viewers, frame, 0, 0.5);
            } else {
                orbit(feet, viewers, frame, 0, 1.8);
                orbit(feet, viewers, frame, 0, 1.0);
            }
            frame = (frame + 1) % PERIOD;
            if (frame == 0 || frame == 10 || frame == 20 || frame == 29) {
                grid(feet, viewers, CAPE, 2, 1.3, 20, Effect.FLYING_GLYPH);
            }
        }

        private static void orbit(Location feet, List<Player> viewers, int frame, int reverseOffset, double height) {
            double step = 2 * Math.PI / PERIOD;
            double forward = frame * step, reverse = (PERIOD - frame - reverseOffset) * step;
            Location point = feet.clone().add(1.2 * Math.cos(forward), height, 1.2 * Math.sin(forward));
            emit(viewers, point, Effect.WITCH_MAGIC, 0, 0, 0, 0, 1);
            point.setX(feet.getX() + 1.2 * Math.cos(reverse));
            point.setZ(feet.getZ() + 1.2 * Math.sin(reverse));
            emit(viewers, point, Effect.WITCH_MAGIC, 0, 0, 0, 0, 1);
        }
    }

    private static void grid(Location feet, List<Player> viewers, String[] shape, int centerColumn, double top,
                             int depthDivisor, Effect particle) {
        if (viewers.isEmpty()) return;
        float yaw = feet.getYaw();
        double angle = -((yaw + 180f) / 60f) + (yaw < -180f ? 3.25 : 2.985);
        double acrossX = Math.cos(angle), acrossZ = -Math.sin(angle);
        // Preserve the original float-rounded forward vector, including at distant world coordinates.
        double facing = Math.toRadians(yaw + 90f);
        double forwardX = (float) (feet.getX() + 0.75 * Math.cos(facing)) - feet.getX();
        double forwardZ = (float) (feet.getZ() + 0.75 * Math.sin(facing)) - feet.getZ();
        Location point = feet.clone();
        boolean red = particle == Effect.COLOURED_DUST;
        for (int row = 0; row < shape.length; row++) {
            double depth = -0.2 - (double) row / depthDivisor;
            point.setY(feet.getY() + top - row * 0.2);
            for (int column = 0; column < shape[row].length(); column++) {
                if (shape[row].charAt(column) != '#') continue;
                double side = (column - centerColumn) * 0.2;
                point.setX(feet.getX() + side * acrossX + depth * forwardX);
                point.setZ(feet.getZ() + side * acrossZ + depth * forwardZ);
                for (int copy = 0; copy < 3; copy++) {
                    emit(viewers, point, particle, red ? 1 : 0, 0, 0, red ? 1 : 0, red ? 0 : 1);
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void emit(List<Player> viewers, Location point, Effect particle,
                             float dx, float dy, float dz, float speed, int count) {
        for (Player viewer : viewers) {
            viewer.spigot().playEffect(point, particle, 0, 0, dx, dy, dz, speed, count, 48);
        }
    }

    private StandaloneCloaks() {}
}
