package com.aermini.gmenuaddon;

import java.awt.Color;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Player;

final class BalloonAndDigits {
    private static final String[] SIX = {"####", "#...", "####", "#..#", "####"};
    private static final int[] RAINBOW = new int[60];

    static {
        for (int i = 0; i < RAINBOW.length; i++) {
            RAINBOW[i] = Color.HSBtoRGB((float) i / RAINBOW.length, 0.83f, 1f) & 0xFFFFFF;
        }
    }

    private BalloonAndDigits() {}

    static void drawDigits(Location eye, List<Player> viewers, int age) {
        Location point = eye.clone();
        int phase = Math.floorMod(age, 180) / 3;
        for (Player viewer : viewers) {
            Location camera = viewer.getEyeLocation();
            double dx = camera.getX() - eye.getX();
            double dz = camera.getZ() - eye.getZ();
            double distance = Math.hypot(dx, dz);
            double rightX, rightZ;
            if (distance < 0.15) {
                // The wearer's own horizontal sightline is undefined here. Use their camera yaw.
                double yaw = Math.toRadians(camera.getYaw());
                rightX = -Math.cos(yaw);
                rightZ = -Math.sin(yaw);
            } else {
                rightX = dz / distance;
                rightZ = -dx / distance;
            }
            for (int digit = 0; digit < 3; digit++) {
                for (int row = 0; row < SIX.length; row++) {
                    for (int col = 0; col < SIX[row].length(); col++) {
                        if (SIX[row].charAt(col) != '#') continue;
                        int column = digit * 6 + col;
                        double offset = (column - 7.5) * 0.155;
                        point.setX(eye.getX() + offset * rightX);
                        point.setY(eye.getY() + 0.56 + (4 - row) * 0.155);
                        point.setZ(eye.getZ() + offset * rightZ);
                        GadgetParticles.dust(viewer, point, RAINBOW[(phase + 3 * column + row) % RAINBOW.length]);
                    }
                }
            }
        }
    }

    static void drawBalloon(Location eye, List<Player> viewers, int age) {
        if (viewers.isEmpty()) return;
        double yaw = Math.toRadians(eye.getYaw());
        double phase = Math.floorMod(age, 112) * Math.PI / 56;
        double right = 0.88 + 0.10 * Math.sin(phase);
        double back = 0.20 + 0.07 * Math.cos(phase);
        Location center = eye.clone().add(-right * Math.cos(yaw) + back * Math.sin(yaw),
                1.03 + 0.06 * Math.sin(phase * 2), -right * Math.sin(yaw) - back * Math.cos(yaw));
        Location hand = eye.clone().add(-0.34 * Math.cos(yaw) - 0.14 * Math.sin(yaw),
                -0.63, -0.34 * Math.sin(yaw) + 0.14 * Math.cos(yaw));
        Location point = eye.clone();
        for (int step = 0; step <= 12; step++) {
            double t = step / 12.0;
            double bow = 0.10 * Math.sin(Math.PI * t);
            point.setX(hand.getX() + t * (center.getX() - hand.getX()) + bow * Math.sin(yaw));
            point.setY(hand.getY() + t * (center.getY() - 0.55 - hand.getY()));
            point.setZ(hand.getZ() + t * (center.getZ() - hand.getZ()) - bow * Math.cos(yaw));
            GadgetParticles.dust(viewers, point, 0xFFF0C7);
        }
        for (int i = 0; i < 3; i++) {
            double a = i * 2 * Math.PI / 3;
            balloonPoint(center, point, viewers, 0.065 * Math.cos(a), -0.55, 0.065 * Math.sin(a), 0xCB2357);
        }
        // Wider shoulders, a tapered neck and a fixed upper-left glint give the shell volume.
        for (int band = 0; band <= 8; band++) {
            double latitude = (band - 4) * Math.PI / 8;
            double height = Math.sin(latitude);
            double radius = 0.37 * Math.cos(latitude) * (1 + 0.22 * height);
            int samples = Math.max(1, (int) Math.round(2 * Math.PI * radius / 0.13));
            for (int i = 0; i < samples; i++) {
                double angle = (i + (band % 2) * 0.5) * 2 * Math.PI / samples;
                double nx = Math.cos(latitude) * Math.cos(angle);
                double nz = Math.cos(latitude) * Math.sin(angle);
                double light = -0.53 * nx + 0.66 * height - 0.53 * nz;
                int color = light > 0.92 ? 0xFFF0F4 : light > 0.66 ? 0xFF91AD
                        : light > 0 ? 0xFD4974 : 0xD32D60;
                balloonPoint(center, point, viewers, radius * Math.cos(angle), 0.48 * height,
                        radius * Math.sin(angle), color);
            }
        }
    }

    private static void balloonPoint(Location center, Location point, List<Player> viewers,
                                     double x, double y, double z, int color) {
        point.setX(center.getX() + x);
        point.setY(center.getY() + y);
        point.setZ(center.getZ() + z);
        GadgetParticles.dust(viewers, point, color);
    }
}
