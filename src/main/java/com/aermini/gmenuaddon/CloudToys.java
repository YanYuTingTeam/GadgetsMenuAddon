package com.aermini.gmenuaddon;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

final class CloudToys {
    private static final int[] WHITE = {0xCADAE5, 0xE1EBF1, 0xF2F8FA, 0xFFFFFF};
    private static final int[] GREY = {0x454A59, 0x505A68, 0x65707D, 0x808994};

    // Overlapping ellipsoids give the cloud a flat underside and a billowing crown.
    private static final Puff[] PUFFS = {
            new Puff(0.00, -0.04, 0.00, 0.67, 0.14, 0.42, 20),
            new Puff(-0.40, 0.05, 0.00, 0.30, 0.21, 0.28, 16),
            new Puff(-0.10, 0.14, -0.04, 0.37, 0.29, 0.30, 22),
            new Puff(0.30, 0.10, -0.04, 0.32, 0.23, 0.27, 18),
            new Puff(0.14, 0.05, 0.21, 0.30, 0.17, 0.21, 13)
    };

    private static final class Puff {
        final double x, y, z, radiusX, radiusY, radiusZ;
        final int samples;

        Puff(double x, double y, double z, double radiusX, double radiusY, double radiusZ, int samples) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.radiusX = radiusX;
            this.radiusY = radiusY;
            this.radiusZ = radiusZ;
            this.samples = samples;
        }
    }

    // Sample the surfaces once, omitting points hidden inside a neighbouring puff.
    private static final class CloudPoint {
        final double x, y, z;
        final int shade;

        CloudPoint(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
            double light = y + 0.18 * z - 0.12 * x;
            shade = light < -0.05 ? 0 : light < 0.06 ? 1 : light < 0.19 ? 2 : 3;
        }
    }

    private static final CloudPoint[] SURFACE = makeSurface();

    private static CloudPoint[] makeSurface() {
        List<CloudPoint> points = new ArrayList<>();
        double goldenAngle = Math.PI * (3 - Math.sqrt(5));
        for (Puff puff : PUFFS) {
            for (int i = 0; i < puff.samples; i++) {
                double up = 1 - 2 * (i + 0.5) / puff.samples;
                double ring = Math.sqrt(1 - up * up);
                double angle = goldenAngle * i;
                double x = puff.x + puff.radiusX * ring * Math.cos(angle);
                double y = puff.y + puff.radiusY * up;
                double z = puff.z + puff.radiusZ * ring * Math.sin(angle);
                if (!insideAnotherPuff(puff, x, y, z)) points.add(new CloudPoint(x, y, z));
            }
        }
        return points.toArray(new CloudPoint[0]);
    }

    private static boolean insideAnotherPuff(Puff source, double x, double y, double z) {
        for (Puff other : PUFFS) {
            if (other == source) continue;
            double dx = (x - other.x) / other.radiusX;
            double dy = (y - other.y) / other.radiusY;
            double dz = (z - other.z) / other.radiusZ;
            if (dx * dx + dy * dy + dz * dz < 1) return true;
        }
        return false;
    }

    static void draw(Location eye, List<Player> viewers, int age, boolean rain) {
        if (viewers.isEmpty()) return;
        double phase = Math.floorMod(age, 96) * Math.PI / 48;
        double x = eye.getX() + 0.10 * Math.sin(phase);
        double y = eye.getY() + (rain ? 1.30 : 0.90) + 0.07 * Math.sin(phase * 2);
        double z = eye.getZ() + 0.06 * Math.cos(phase);
        double width = rain ? 1.34 : 1;
        Location point = eye.clone();
        int[] palette = rain ? GREY : WHITE;
        for (CloudPoint cloud : SURFACE) {
            point.setX(x + cloud.x * width);
            point.setY(y + cloud.y);
            point.setZ(z + cloud.z * width);
            GadgetParticles.dust(viewers, point, palette[cloud.shade]);
        }
        if (rain) drawRain(viewers, point, x, y, z);
    }

    @SuppressWarnings("deprecation")
    private static void drawRain(List<Player> viewers, Location point, double x, double y, double z) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 4; i++) {
            double angle = random.nextDouble(2 * Math.PI);
            double radius = Math.sqrt(random.nextDouble());
            point.setX(x + 0.82 * radius * Math.cos(angle));
            point.setZ(z + 0.50 * radius * Math.sin(angle));
            point.setY(y - 0.17);
            for (Player viewer : viewers) {
                viewer.spigot().playEffect(point, Effect.WATERDRIP, 0, 0, 0, 0, 0, 0, 0, 48);
            }
            // WATERDRIP hangs briefly. The short blue streak makes fresh rainfall visible immediately.
            point.setY(y - 0.22 - random.nextDouble(0.72));
            GadgetParticles.dust(viewers, point, 0x80B9E3);
            point.setY(point.getY() + 0.08);
            GadgetParticles.dust(viewers, point, 0xA6D6EB);
        }
    }

    private CloudToys() {}
}
