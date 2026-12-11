package com.aermini.gmenuaddon;

import java.util.List;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

final class PhoenixWings {
    private enum Plumage {
        CRIMSON(219, 29, 35), VERMILION(255, 71, 16), AMBER(255, 146, 18),
        GOLD(255, 196, 50), PALE_GOLD(255, 240, 150);

        final float red, green, blue;

        Plumage(int red, int green, int blue) {
            this.red = red / 255f;
            this.green = green / 255f;
            this.blue = blue / 255f;
        }
    }

    private final Location feet;
    private final Location point;
    private final List<Player> viewers;
    private final double cosYaw, sinYaw, spread, wave;

    private PhoenixWings(Location feet, List<Player> viewers, int ageTicks) {
        this.feet = feet;
        this.point = feet.clone();
        this.viewers = viewers;
        double yaw = Math.toRadians(feet.getYaw());
        cosYaw = Math.cos(yaw);
        sinYaw = Math.sin(yaw);
        spread = 0.5 + 0.5 * Math.cos(Math.floorMod(ageTicks, 48) * Math.PI / 24);
        wave = Math.floorMod(ageTicks, 100) / 30.0 - 0.12;
    }

    static void draw(Location feet, List<Player> viewers, int ageTicks) {
        if (viewers.isEmpty()) return;
        PhoenixWings frame = new PhoenixWings(feet, viewers, ageTicks);
        frame.wing(-1);
        frame.wing(1);
        frame.tail(Math.floorMod(ageTicks, 64) * Math.PI / 32);
    }

    private static double leadingEdge(double span) {
        return 1.48 + 0.97 * span + 0.22 * Math.sin(Math.PI * span);
    }

    private void wing(int side) {
        for (int i = 0; i <= 12; i++) {
            double span = i / 12.0;
            double x = 0.15 + 1.94 * span;
            boolean lit = Math.abs(span - wave) < 0.12;
            wingPoint(side, x, leadingEdge(span), 0.24 + 0.36 * span,
                    lit ? Plumage.PALE_GOLD : Plumage.GOLD);
            if (lit && i % 3 == 0) spark();
        }

        for (int i = 0; i < 7; i++) {
            double span = (i + 0.25) / 7;
            double rootX = 0.15 + 1.94 * span;
            double rootY = leadingEdge(span) - 0.06;
            double lengthX = 0.27 + 0.57 * span;
            double drop = 0.82 + 0.32 * Math.sin(Math.PI * span) - 0.45 * span;
            boolean lit = Math.abs(span - wave) < 0.16;
            for (int step = 1; step <= 5; step++) {
                double t = step / 5.0;
                double quill = rootX + lengthX * t * (0.55 + 0.45 * t);
                double y = rootY - drop * t;
                double back = 0.27 + 0.36 * span + 0.26 * t;
                double vane = 0.13 * Math.sin(Math.PI * t);
                wingPoint(side, quill + vane, y, back, lit ? Plumage.PALE_GOLD : Plumage.AMBER);
                if (step < 5) {
                    wingPoint(side, quill - vane, y - vane, back,
                            step < 3 ? Plumage.VERMILION : Plumage.CRIMSON);
                }
            }
        }
    }

    private void wingPoint(int side, double span, double height, double depth, Plumage color) {
        // Fold long flight feathers backwards on the downstroke, rotating about the shoulder.
        double lever = span - 0.15;
        double fold = 1 - spread;
        place(side * (span - 0.34 * lever * fold), height - 0.48 * lever * fold,
                depth + 0.49 * lever * fold, color);
    }

    private void tail(double phase) {
        for (int plume = -1; plume <= 1; plume++) {
            for (int step = 0; step <= 9; step++) {
                double t = step / 9.0;
                double sway = 0.14 * t * t * Math.sin(phase - 2.6 * t + plume * 0.55);
                double x = plume * (0.07 + 0.60 * t * t) + sway;
                double y = 1.39 - (plume == 0 ? 1.17 : 0.95) * t + 0.07 * t * Math.sin(phase - 2.2 * t);
                double back = 0.29 + (plume == 0 ? 1.15 : 0.91) * t;
                place(x, y, back, step > 6 ? Plumage.GOLD : Plumage.VERMILION);
                if (step == 6 || step == 7) {
                    place(x - 0.085, y, back, Plumage.CRIMSON);
                    place(x + 0.085, y, back, Plumage.AMBER);
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void place(double side, double height, double back, Plumage color) {
        point.setX(feet.getX() + side * cosYaw + back * sinYaw);
        point.setY(feet.getY() + height);
        point.setZ(feet.getZ() + side * sinYaw - back * cosYaw);
        for (Player viewer : viewers) {
            viewer.spigot().playEffect(point, Effect.COLOURED_DUST, 0, 0,
                    color.red, color.green, color.blue, 1, 0, 48);
        }
    }

    @SuppressWarnings("deprecation")
    private void spark() {
        for (Player viewer : viewers) {
            viewer.spigot().playEffect(point, Effect.FLAME, 0, 0, 0, 0.02f, 0, 0.3f, 0, 48);
        }
    }
}
