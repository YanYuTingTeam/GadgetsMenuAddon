package com.aermini.gmenuaddon;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Renders independent GLOBAL halos through the particle API of the installed GadgetsMenu. */
final class NativeParticles {
    private static final String PACKAGE = "com.yapzhenyie.GadgetsMenu.";
    private final Plugin gadgetsMenu;
    private final Map<String, Effect> effects = new HashMap<>();
    private final Method displayToEveryone;
    private final Method displayToPlayer;

    NativeParticles(Plugin gadgetsMenu) {
        this.gadgetsMenu = gadgetsMenu;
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
            FileConfiguration settings = gadgetsMenu.getConfig();
            boolean everyone = settings.getBoolean("Settings.Show-Particle-Effect-To-Everyone", true);
            boolean hideVanished = settings.getBoolean("Settings.Hide-Particle-Effect-For-Vanished-Player", true);
            return new Runnable() {
                private int frame;

                @Override public void run() {
                    // One revolution in 20 frames, one frame every two server ticks, in both editions.
                    double angle = frame * Math.PI / 10;
                    Location point = wearer.getLocation().add(0.43 * Math.cos(angle), 2.0, 0.43 * Math.sin(angle));
                    frame = (frame + 1) % 20;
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
    }
}
