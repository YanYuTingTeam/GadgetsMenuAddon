package com.aermini.gmenuaddon;

import com.aermini.gmenuaddon.nms.NmsVersion;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Normalizes only the finished, display-only stack in an add-on inventory. */
final class MenuPotions {
    private static final NmsVersion SERVER = NmsVersion.detect(Bukkit.getServer());
    private static boolean warned;

    private MenuPotions() {}

    static boolean usesModernClient(Player viewer) {
        if (SERVER != NmsVersion.V1_8_R3) return false;
        try {
            Plugin via = Bukkit.getPluginManager().getPlugin("ViaVersion");
            if (via != null && via.isEnabled()) {
                ClassLoader loader = via.getClass().getClassLoader();
                Class<?> entry;
                try {
                    entry = loader.loadClass("com.viaversion.viaversion.api.Via");
                } catch (ClassNotFoundException olderApi) {
                    entry = loader.loadClass("us.myles.ViaVersion.api.Via");
                }
                Method api = entry.getMethod("getAPI");
                int protocol = (int) api.getReturnType().getMethod("getPlayerVersion", UUID.class)
                        .invoke(api.invoke(null), viewer.getUniqueId());
                if (protocol > 0) return protocol >= 335;
            }
            Plugin support = Bukkit.getPluginManager().getPlugin("ProtocolSupport");
            if (support != null && support.isEnabled()) {
                Class<?> api = support.getClass().getClassLoader().loadClass("protocolsupport.api.ProtocolSupportAPI");
                Method version = api.getMethod("getProtocolVersion", Player.class);
                return (int) version.getReturnType().getMethod("getId").invoke(version.invoke(null, viewer)) >= 335;
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            warn(e);
        }
        return false;
    }

    static ItemStack display(ItemStack icon, boolean selected, boolean modernClientOnLegacy) {
        if (SERVER == NmsVersion.UNKNOWN) return icon;
        try {
            return Access.INSTANCE.display(icon, selected, modernClientOnLegacy);
        } catch (ReflectiveOperationException | LinkageError e) {
            warn(e);
            return icon;
        }
    }

    private static void warn(Throwable e) {
        if (!warned) {
            warned = true;
            Bukkit.getLogger().warning("[GadgetsMenuAddon] 无法调整菜单药水显示: " + e);
        }
    }

    private static final class Access {
        static final Access INSTANCE;
        static {
            try {
                INSTANCE = new Access();
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        final Method toNative, toBukkit, getTag, setTag, set, setInt, setString, setDamage;
        final Method legacyEffects, color;
        final Constructor<?> compound, list;
        final Object glintEffects;

        Access() throws ReflectiveOperationException {
            boolean legacy = SERVER == NmsVersion.V1_8_R3;
            String version = legacy ? "v1_8_R3" : "v1_12_R1";
            String nms = "net.minecraft.server." + version + ".";
            Class<?> craft = Class.forName("org.bukkit.craftbukkit." + version + ".inventory.CraftItemStack");
            Class<?> stack = Class.forName(nms + "ItemStack");
            Class<?> tag = Class.forName(nms + "NBTTagCompound");
            Class<?> base = Class.forName(nms + "NBTBase");
            compound = tag.getConstructor();
            list = Class.forName(nms + "NBTTagList").getConstructor();
            toNative = craft.getMethod("asNMSCopy", ItemStack.class);
            toBukkit = craft.getMethod("asCraftMirror", stack);
            getTag = stack.getMethod("getTag");
            setTag = stack.getMethod("setTag", tag);
            setDamage = stack.getMethod("setData", int.class);
            set = tag.getMethod("set", String.class, base);
            setInt = tag.getMethod("setInt", String.class, int.class);
            setString = tag.getMethod("setString", String.class, String.class);
            if (legacy) {
                Class<?> brewer = Class.forName(nms + "PotionBrewer");
                legacyEffects = brewer.getMethod("getEffects", int.class, boolean.class);
                color = brewer.getMethod("a", Collection.class);
                Object effect = Class.forName(nms + "MojangsonParser").getMethod("parse", String.class)
                        .invoke(null, "{CustomPotionEffects:[{Id:1b,Duration:1}]}");
                glintEffects = tag.getMethod("get", String.class).invoke(effect, "CustomPotionEffects");
            } else {
                legacyEffects = null;
                glintEffects = null;
                color = Class.forName(nms + "PotionUtil").getMethod("c", stack);
            }
        }

        ItemStack display(ItemStack icon, boolean selected, boolean translated) throws ReflectiveOperationException {
            Object stack = toNative.invoke(null, icon);
            Object tag = getTag.invoke(stack);
            if (tag == null) {
                tag = compound.newInstance();
                setTag.invoke(stack, tag);
            }
            if (SERVER == NmsVersion.V1_12_R1) {
                // Vanilla chooses glint from the enchantments OR the combined base and custom effects.
                setInt.invoke(tag, "CustomPotionColor", color.invoke(null, stack));
                setString.invoke(tag, "Potion", "minecraft:water");
            } else if (translated) {
                // Via converts damage into a new base potion. Keep the old tint and splash shape separately.
                int damage = icon.getDurability() & 0xffff;
                Object effects = legacyEffects.invoke(null, damage, false);
                setInt.invoke(tag, "CustomPotionColor", color.invoke(null, effects));
                setDamage.invoke(stack, (damage & 0x4000) == 0 ? 0 : 0x4000);
            }
            // Native 1.8 uses damage for tint, but a present custom-effect list alone determines glint.
            Object effects = SERVER == NmsVersion.V1_8_R3 && selected && !translated ? glintEffects : list.newInstance();
            set.invoke(tag, "CustomPotionEffects", effects);
            return (ItemStack) toBukkit.invoke(null, stack);
        }
    }
}
