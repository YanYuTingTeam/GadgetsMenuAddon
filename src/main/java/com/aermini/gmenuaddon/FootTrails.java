package com.aermini.gmenuaddon;

import java.util.List;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.entity.Player;

enum FootTrails {
    BLUE_DROPS("lzzh", Effect.WATERDRIP),
    PURPLE_MIST("zybh", Effect.WITCH_MAGIC),
    FIREWORK("yhhj", Effect.FIREWORKS_SPARK),
    FLAME("lhhj", Effect.FLAME),
    ANGER("nqbf", Effect.VILLAGER_THUNDERCLOUD),
    LAVA("yjhj", Effect.LAVADRIP),
    CRIT("bjhj", Effect.CRIT),
    MUSIC("yyzh", Effect.NOTE),
    ENDER("myzh", Effect.PORTAL),
    MAGIC("mfhj", Effect.MAGIC_CRIT),
    WHITE_STAR("bxzh", Effect.INSTANT_SPELL),
    INK_SMOKE("mybh", Effect.PARTICLE_SMOKE),
    WATER("szhj", Effect.SPLASH);

    private final String id;
    private final Effect effect;

    FootTrails(String id, Effect effect) {
        this.id = id;
        this.effect = effect;
    }

    static FootTrails forId(String id) {
        for (FootTrails trail : values()) {
            if (trail.id.equals(id)) return trail;
        }
        return null;
    }

    void draw(Location feet, List<Player> viewers, int age) {
        if (viewers.isEmpty()) return;
        int beat = Math.floorMod(age, 96) / 4;
        double swing = Math.sin(beat * Math.PI / 3);
        double yaw = Math.toRadians(feet.getYaw());
        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);
        Location point = feet.clone();
        for (int shoe = -1; shoe <= 1; shoe += 2) {
            double side = shoe * 0.23;
            double behind = 0.10 + shoe * 0.09 * swing;
            point.setX(feet.getX() + side * rightX + behind * rightZ);
            point.setZ(feet.getZ() + side * rightZ - behind * rightX);
            point.setY(feet.getY() + 0.10);
            if (this == MUSIC) {
                // The legacy note particle reads its hue from the directional X component.
                float hue = ((beat + (shoe > 0 ? 6 : 0)) % 24) / 24f;
                emit(viewers, point, effect, hue, 0, 0, 1, 0);
            } else {
                emit(viewers, point, effect, 0.035f, 0.015f, 0.035f, 0.015f, 1);
            }
        }

        // A short changing heel mark remains visible when standing, and lingers behind a moving player.
        double heel = (beat % 2 == 0 ? -0.15 : 0.15);
        double behind = 0.32 + 0.05 * swing;
        point.setX(feet.getX() + heel * rightX + behind * rightZ);
        point.setZ(feet.getZ() + heel * rightZ - behind * rightX);
        point.setY(feet.getY() + 0.07);
        switch (this) {
            case BLUE_DROPS:
                GadgetParticles.dust(viewers, point, 0x45AEFF);
                break;
            case PURPLE_MIST:
                GadgetParticles.dust(viewers, point, 0xAB67DB);
                break;
            case WATER:
                emit(viewers, point, Effect.WATERDRIP, 0, 0, 0, 0, 1);
                break;
            case LAVA:
                GadgetParticles.dust(viewers, point, 0xFF6D18);
                break;
            case WHITE_STAR:
                GadgetParticles.dust(viewers, point, 0xFFFFFF);
                break;
            default:
                break;
        }
    }

    @SuppressWarnings("deprecation")
    private static void emit(List<Player> viewers, Location point, Effect particle, float x, float y, float z,
                             float speed, int count) {
        for (Player viewer : viewers) {
            viewer.spigot().playEffect(point, particle, 0, 0, x, y, z, speed, count, 32);
        }
    }
}
