package com.aermini.gmenuaddon;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Creates a private frame renderer for each equipped GLOBAL copy of a native effect. */
final class ClassicCloaks {
    private static final String CLOAKS = "com.yapzhenyie.GadgetsMenu.cosmetics.cloaks.";
    private final Field wearerId;
    private final Method onUpdate;
    private final Constructor<?> hero;
    private final Constructor<?> bat;
    private final Constructor<?> mystical;

    ClassicCloaks(Plugin gadgetsMenu) {
        if (gadgetsMenu == null) {
            wearerId = null;
            onUpdate = null;
            hero = bat = mystical = null;
            return;
        }
        try {
            ClassLoader loader = gadgetsMenu.getClass().getClassLoader();
            Class<?> cloak = loader.loadClass(CLOAKS + "types.Cloak");
            Class<?> type = loader.loadClass(CLOAKS + "CloakType");
            wearerId = cloak.getDeclaredField("uuid");
            wearerId.setAccessible(true);
            onUpdate = cloak.getMethod("onUpdate");
            hero = renderer(type, "SUPERHERO");
            bat = renderer(type, "VAMPIRE_WINGS");
            mystical = renderer(type, "MYSTICAL");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not bind GadgetsMenu cloak renderers", e);
        }
    }

    private static Constructor<?> renderer(Class<?> type, String name) throws ReflectiveOperationException {
        Object cloakType = type.getField(name).get(null);
        Class<?> implementation = (Class<?>) type.getMethod("getClazz").invoke(cloakType);
        return implementation.getConstructor(UUID.class);
    }

    Runnable hero(Player wearer) {
        return hero == null ? () -> StandaloneCloaks.hero(wearer) : bind(hero, wearer);
    }

    Runnable bat(Player wearer) {
        return bat == null ? () -> StandaloneCloaks.bat(wearer) : bind(bat, wearer);
    }

    Runnable mystical(Player wearer) {
        return mystical == null ? new StandaloneCloaks.Mystical(wearer) : bind(mystical, wearer);
    }

    private Runnable bind(Constructor<?> constructor, Player wearer) {
        try {
            // A null owner skips native permissions, equipment, listener and scheduler registration.
            // Each wearer still receives a new animation instance (Mystical keeps its own frame index).
            Object renderer = constructor.newInstance((Object) null);
            wearerId.set(renderer, wearer.getUniqueId());
            return () -> draw(renderer);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not prepare GadgetsMenu cloak renderer", e);
        }
    }

    private void draw(Object renderer) {
        try {
            onUpdate.invoke(renderer);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("GadgetsMenu cloak frame failed", e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Could not access GadgetsMenu cloak renderer", e);
        }
    }

    static List<Player> wingViewers(Plugin gadgetsMenu, Player wearer, Location feet) {
        if (gadgetsMenu != null && !gadgetsMenu.getConfig().getBoolean("Settings.Show-Cloak-Effect-To-Everyone", true)) {
            return Collections.singletonList(wearer);
        }
        boolean hideVanished = gadgetsMenu == null
                || gadgetsMenu.getConfig().getBoolean("Settings.Hide-Cloak-Effect-For-Vanished-Player", true);
        if (hideVanished && wearer.getGameMode() == GameMode.SPECTATOR) return Collections.singletonList(wearer);
        List<Player> viewers = new ArrayList<>();
        for (Player viewer : feet.getWorld().getPlayers()) {
            if (hideVanished && !viewer.equals(wearer) && !viewer.canSee(wearer)) continue;
            if (viewer.getLocation().distanceSquared(feet) <= 48 * 48) viewers.add(viewer);
        }
        return viewers;
    }
}
