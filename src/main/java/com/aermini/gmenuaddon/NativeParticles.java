package com.aermini.gmenuaddon;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Renders GLOBAL halos with the installed GadgetsMenu particle API or legacy Bukkit. */
final class NativeParticles {
    private static final String PACKAGE = "com.yapzhenyie.GadgetsMenu.";
    private final Plugin gadgetsMenu;
    private final Map<String, Effect> effects = new HashMap<>();
    private final Method displayToEveryone;
    private final Method displayToPlayer;

    NativeParticles(Plugin gadgetsMenu) {
        this.gadgetsMenu = gadgetsMenu;
        if (gadgetsMenu == null) {
            displayToEveryone = displayToPlayer = null;
            loadLegacyEffects();
            return;
        }
        try {
            ClassLoader loader = gadgetsMenu.getClass().getClassLoader();
            Class<?> type = loader.loadClass(PACKAGE + "cosmetics.particles.ParticleType");
            Class<?> particle = loader.loadClass(PACKAGE + "utils.ParticleEffect");
            displayToEveryone = particle.getMethod("display", Location.class, boolean.class, Player.class, float.class, int.class);
            displayToPlayer = particle.getMethod("display", Location.class, Player.class, float.class, int.class);
            Method volatility;
            try {
                volatility = type.getMethod("isVolatileParticleEffect", particle);
            } catch (NoSuchMethodException freeEdition) {
                Class<?> manager = loader.loadClass(PACKAGE + "cosmetics.particles.ParticleManager");
                volatility = manager.getMethod("isVolatileParticleEffect", particle);
            }
            Method name = type.getMethod("getName");
            Method nativeEffect = type.getMethod("getParticleEffect");
            for (Object item : (List<?>) type.getMethod("values").invoke(null)) {
                String id = (String) name.invoke(item);
                Object effect = nativeEffect.invoke(item);
                boolean isVolatile = (boolean) volatility.invoke(null, effect);
                int count = !isVolatile && "SLIME".equals(((Enum<?>) effect).name()) ? 5 : 1;
                effects.put(id.toLowerCase(Locale.ROOT), new Effect(effect, isVolatile ? 0.0F : 5.0F, count));
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not bind GadgetsMenu particle effects", e);
        }
    }

    private void loadLegacyEffects() {
        // Legacy Bukkit names refer to client particles, e.g. SMALL_SMOKE is "townaura".
        legacy("Town Aura", org.bukkit.Effect.SMALL_SMOKE, 5, 1);
        legacy("Happy Villager", org.bukkit.Effect.HAPPY_VILLAGER, 5, 1);
        legacy("Flame", org.bukkit.Effect.FLAME, 0, 1);
        legacy("Mob Spell", org.bukkit.Effect.POTION_SWIRL, 5, 1);
        legacy("Heart", org.bukkit.Effect.HEART, 5, 1);
        legacy("Fireworks Spark", org.bukkit.Effect.FIREWORKS_SPARK, 0, 1);
        legacy("Smoke", org.bukkit.Effect.PARTICLE_SMOKE, 0, 1);
        legacy("Portal", org.bukkit.Effect.PORTAL, 0, 1);
        legacy("Note", org.bukkit.Effect.NOTE, 5, 1);
        legacy("Spell", org.bukkit.Effect.SPELL, 5, 1);
        legacy("Angry Villager", org.bukkit.Effect.VILLAGER_THUNDERCLOUD, 5, 1);
        legacy("Witch Spell", org.bukkit.Effect.WITCH_MAGIC, 5, 1);
        legacy("Instant Spell", org.bukkit.Effect.INSTANT_SPELL, 5, 1);
        legacy("Magic Crit", org.bukkit.Effect.MAGIC_CRIT, 0, 1);
        legacy("Crit", org.bukkit.Effect.CRIT, 0, 1);
        legacy("Drip Lava", org.bukkit.Effect.LAVADRIP, 5, 1);
        legacy("Drip Water", org.bukkit.Effect.WATERDRIP, 5, 1);
        legacy("Water Splash", org.bukkit.Effect.SPLASH, 5, 1);
        legacy("Redstone", org.bukkit.Effect.COLOURED_DUST, 5, 1);
        legacy("Enchantment Table", org.bukkit.Effect.FLYING_GLYPH, 0, 1);
        legacy("Slime", org.bukkit.Effect.SLIME, 5, 5);
    }

    private void legacy(String id, org.bukkit.Effect particle, float speed, int count) {
        effects.put(id.toLowerCase(Locale.ROOT), new Effect(particle, speed, count));
    }

    Effect resolve(String id) {
        return effects.get(id.trim().toLowerCase(Locale.ROOT));
    }

    final class Effect {
        private final Object particle;
        private final float speed;
        private final int count;

        private Effect(Object particle, float speed, int count) {
            this.particle = particle;
            this.speed = speed;
            this.count = count;
        }

        Runnable bind(Player wearer) {
            FileConfiguration settings = gadgetsMenu == null ? null : gadgetsMenu.getConfig();
            boolean everyone = settings == null || settings.getBoolean("Settings.Show-Particle-Effect-To-Everyone", true);
            boolean hideVanished = settings == null || settings.getBoolean("Settings.Hide-Particle-Effect-For-Vanished-Player", true);
            return new Runnable() {
                private int frame;

                @Override public void run() {
                    // One revolution in 20 frames, one frame every two server ticks, in both editions.
                    double angle = frame * Math.PI / 10;
                    Location point = wearer.getLocation().add(0.43 * Math.cos(angle), 2.0, 0.43 * Math.sin(angle));
                    frame = (frame + 1) % 20;
                    if (gadgetsMenu == null) {
                        displayLegacy(wearer, point);
                        return;
                    }
                    try {
                        if (everyone) displayToEveryone.invoke(particle, point, hideVanished, wearer, speed, count);
                        else displayToPlayer.invoke(particle, point, wearer, speed, count);
                    } catch (InvocationTargetException e) {
                        throw new IllegalStateException("GadgetsMenu particle frame failed", e.getCause());
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException("Could not access GadgetsMenu particle renderer", e);
                    }
                }
            };
        }

        @SuppressWarnings("deprecation")
        private void displayLegacy(Player wearer, Location point) {
            for (Player viewer : point.getWorld().getPlayers()) {
                if (viewer != wearer && (wearer.getGameMode() == GameMode.SPECTATOR || !viewer.canSee(wearer))) continue;
                if (viewer.getLocation().distanceSquared(point) <= 48 * 48) {
                    viewer.spigot().playEffect(point, (org.bukkit.Effect) particle, 0, 0, 0, 0, 0, speed, count, 48);
                }
            }
        }
    }
}
