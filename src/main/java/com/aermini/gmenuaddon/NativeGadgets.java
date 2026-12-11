package com.aermini.gmenuaddon;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.bukkit.ChatColor;
import org.bukkit.entity.Entity;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Binds the installed GadgetsMenu API without bundling either edition's classes. */
final class NativeGadgets {
    private static final String ROOT = "com.yapzhenyie.GadgetsMenu.";
    private static final String MAIN_OPENER = ROOT + "menu.menus.MainMenu";

    private enum Kind {
        HATS("hats.standard.Hat", "Hat"),
        ANIMATED_HATS("hats.animated.AnimatedHat", "AnimatedHat"),
        PARTICLES("particles.Particle", "Particle"),
        SUITS("suits.SuitEquipment", "SuitEquipment"),
        GADGETS("gadgets.Gadget", "Gadget"),
        PETS("pets.Pet", "Pet"),
        MINIATURES("miniatures.Miniature", "Miniature"),
        MORPHS("morphs.Morph", "Morph"),
        BANNERS("banners.Banner", "Banner"),
        EMOTES("emotes.Emote", "Emote"),
        CLOAKS("cloaks.Cloak", "Cloak");

        final String typePath;
        final String operation;

        Kind(String typePath, String operation) {
            this.typePath = "cosmetics." + typePath;
            this.operation = operation;
        }
    }

    static final class Entry {
        final String category;
        final String id;
        final String permission;
        final String name;
        final String rarity;
        private final Binding binding;
        private final Object nativeType;
        private final ItemStack icon;
        private final List<String> lockedLore;
        private final List<String> unlockedLore;

        private Entry(Binding binding, Object nativeType, String id, String permission,
                      String name, String rarity, ItemStack icon, List<String> lockedLore, List<String> unlockedLore) {
            this.binding = binding;
            this.nativeType = nativeType;
            this.category = binding.name;
            this.id = id;
            this.permission = permission;
            this.name = name;
            this.rarity = rarity;
            this.icon = icon;
            this.lockedLore = lockedLore;
            this.unlockedLore = unlockedLore;
        }

        ItemStack icon() {
            return icon.clone();
        }

        List<String> lore(boolean owned) {
            return owned ? unlockedLore : lockedLore;
        }

        List<String> lore(Player player, boolean owned) {
            if (owned && binding.petLore != null && !unlockedLore.isEmpty()) {
                return binding.petLore(player, nativeType, unlockedLore);
            }
            return lore(owned);
        }
    }

    private final ClassLoader loader;
    private final boolean premium;
    private final Class<?> playerManager;
    private final Class<?> materialType;
    private final Method item;
    private final MethodHandle getPlayerManager;
    private final Method currentPet;
    private final Method petEntity;
    private final Method entityPet;
    private final Method entityNms;
    private final Method setPetName;
    private final Method checkWorld;
    private final Method noPermission;
    private final Method resetCosmetics;
    private final List<Entry> entries;
    private final Map<String, ItemStack> categoryIcons = new LinkedHashMap<>();
    private final String mainTitle;
    private final boolean dynamicTitle;

    NativeGadgets(JavaPlugin addon) {
        Plugin plugin = addon.getServer().getPluginManager().getPlugin("GadgetsMenu");
        if (plugin == null || !plugin.isEnabled()) {
            throw new IllegalStateException("GadgetsMenu is not enabled");
        }
        loader = plugin.getClass().getClassLoader();
        premium = optionalType("cosmetics.type.CosmeticType") != null;
        playerManager = type("player.PlayerManager");
        materialType = type("utils.GMaterial");
        item = method(type("utils.items.ItemUtils"), "item", String.class, materialType);
        getPlayerManager = pluginMethod(plugin, "getPlayerManager", playerManager, Player.class);
        currentPet = method(playerManager, "getCurrentPet");
        petEntity = method(currentPet.getReturnType(), premium ? "getPet" : "getEntity");
        entityPet = premium ? method(currentPet.getReturnType(), "getEntityPet") : null;
        entityNms = premium ? method(entityPet.getReturnType(), "getEntityNMS") : null;
        setPetName = premium ? method(entityNms.getReturnType(), "setCustomNameNMS", String.class) : null;
        checkWorld = method(type("utils.WorldUtils"), "isWorldEnabled", Player.class, boolean.class);
        Class<?> permissionUtils = type("utils.PermissionUtils");
        // 5.23.2 widened the first parameter; the four-argument form checks the category wildcard.
        Method senderCheck = optionalMethod(permissionUtils, "noPermission",
                CommandSender.class, String.class, String.class, boolean.class);
        noPermission = senderCheck != null ? senderCheck : method(permissionUtils, "noPermission",
                Player.class, String.class, String.class, boolean.class);
        resetCosmetics = method(playerManager, "unequipActiveCosmetics");
        Object settings = callPlugin(pluginMethod(plugin, "getGadgetsMenuData", type("GadgetsMenuData")));
        mainTitle = (String) read(settings, "getMainMenuGUIName");
        dynamicTitle = premium && (mainTitle.indexOf('%') >= 0 || mainTitle.indexOf('{') >= 0);

        List<Entry> all = new ArrayList<>();
        Class<?> menuType = type("cosmetics.MainMenuType");
        for (Object menu : list(invoke(method(menuType, "values"), null))) {
            Object category = read(menu, "getCategory");
            if (!(Boolean) read(category, "isEnabled")) {
                continue;
            }
            Kind kind = Kind.valueOf(((Enum<?>) category).name());
            String categoryName = (String) read(category, "getName");
            Object material = read(menu, "getMaterial");
            if ("CUSTOM_MATERIAL_1".equals(((Enum<?>) read(material, "getEnumMaterial")).name())) {
                Object patterns = invoke(method(type("utils.cosmetics.banners.PatternLettersManager"), "bannerLetterB"), null);
                material = bannerMaterial(patterns);
            }
            ItemStack icon = materialIcon(material, (String) read(menu, "getDisplayName"));
            ItemMeta meta = icon.getItemMeta();
            meta.setLore(coloredLore(read(menu, "getLore")));
            icon.setItemMeta(meta);
            categoryIcons.put(categoryName.toLowerCase(Locale.ROOT), icon);
            new Binding(kind, categoryName).collect(all);
        }
        entries = Collections.unmodifiableList(all);
    }

    List<Entry> entries() {
        return entries;
    }

    boolean applyPetName(Player owner, String name, Entity expected) {
        Object manager = callPlugin(getPlayerManager, owner);
        Object pet = manager == null ? null : invoke(currentPet, manager);
        if (pet == null) return false;
        Entity entity = (Entity) invoke(petEntity, pet);
        if (entity == null || entity.isDead() || (expected != null && !expected.equals(entity))) return false;
        if (premium) {
            // Premium's CraftNMSCreature ignores the Bukkit name setters.
            if (!name.equals(entity.getCustomName()) || (!name.isEmpty() && !entity.isCustomNameVisible())) {
                Object nms = invoke(entityNms, invoke(entityPet, pet));
                invoke(setPetName, nms, name);
            }
        } else {
            if (!name.equals(entity.getCustomName())) entity.setCustomName(name);
            if (entity.isCustomNameVisible() != !name.isEmpty()) entity.setCustomNameVisible(!name.isEmpty());
        }
        return true;
    }

    ItemStack categoryIcon(String category) {
        ItemStack icon = categoryIcons.get(category.replace('_', ' ').toLowerCase(Locale.ROOT));
        return icon == null ? null : icon.clone();
    }

    boolean owns(Player player, Entry entry) {
        return !(Boolean) invoke(noPermission, null, player, entry.permission, entry.binding.wildcard, false);
    }

    boolean isEquipped(Player player, Entry entry) {
        Object manager = callPlugin(getPlayerManager, player);
        return manager != null && selected(manager, entry);
    }

    private boolean selected(Object manager, Entry entry) {
        Object equipped = invoke(entry.binding.selected, manager);
        if (entry.binding.kind == Kind.SUITS) {
            return equipped instanceof Map && ((Map<?, ?>) equipped).containsValue(entry.nativeType);
        }
        return equipped == entry.nativeType;
    }

    boolean equip(Player player, Entry entry) {
        if (!(Boolean) invoke(checkWorld, null, player, false) || !owns(player, entry)) {
            return false;
        }
        Object manager = callPlugin(getPlayerManager, player);
        if (manager == null) {
            return false;
        }
        Binding bind = entry.binding;
        // These are the same requirement checks as the native GUI (region, armor, TPS, etc.).
        if (premium) {
            if (!(Boolean) invoke(bind.requirement, entry.nativeType, manager)) {
                return false;
            }
            invoke(bind.equip, entry.nativeType, manager);
        } else {
            if (!(Boolean) invoke(bind.requirement, null, player, entry.nativeType)) {
                return false;
            }
            if (bind.kind == Kind.SUITS) {
                invoke(bind.equip, manager, read(entry.nativeType, "getArmorType"), entry.nativeType);
            } else {
                invoke(bind.equip, manager, entry.nativeType);
            }
        }
        return selected(manager, entry);
    }

    void unequip(Player player, Entry entry) {
        Object manager = callPlugin(getPlayerManager, player);
        if (manager == null || !selected(manager, entry)) {
            return;
        }
        if (premium) {
            invoke(entry.binding.unequip, entry.nativeType, manager);
        } else if (entry.binding.kind == Kind.SUITS) {
            invoke(entry.binding.unequip, manager, read(entry.nativeType, "getArmorType"));
        } else {
            invoke(entry.binding.unequip, manager);
        }
    }

    void reset(Player player) {
        Object manager = callPlugin(getPlayerManager, player);
        if (manager != null) {
            invoke(resetCosmetics, manager);
        }
    }

    boolean isMainMenu(InventoryOpenEvent event) {
        if (event.getInventory().getType() != InventoryType.CHEST || event.getInventory().getHolder() != null
                || (!dynamicTitle && !mainTitle.equals(event.getView().getTitle()))) {
            return false;
        }
        // Both supported versions create a chest with a null holder and synchronously call
        // Player.openInventory from MainMenu.openMainMenu. Check the *direct* native caller:
        // another plugin can open a second inventory inside the first inventory's open event.
        boolean sawCraftOpen = false;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if ("openInventory".equals(frame.getMethodName())
                    && frame.getClassName().startsWith("org.bukkit.craftbukkit.")) {
                sawCraftOpen = true;
            } else if (sawCraftOpen) {
                return MAIN_OPENER.equals(frame.getClassName()) && "openMainMenu".equals(frame.getMethodName());
            }
        }
        return false;
    }

    /** The old Free API puts checks in each category manager, Premium puts them on the type. */
    private final class Binding {
        final Kind kind;
        final String name;
        final String wildcard;
        final Class<?> cosmetic;
        final Method requirement;
        final Method equip;
        final Method unequip;
        final Method selected;
        final Method petLore;
        final Method initPetData;
        final Method getPetData;

        Binding(Kind kind, String name) {
            this.kind = kind;
            this.name = name;
            cosmetic = type(kind.typePath + "Type");
            Object permission = invoke(method(type("utils.EnumPermission"), "valueOf", String.class), null, kind.name());
            wildcard = (String) read(permission, "getPermission");
            selected = method(playerManager, (premium ? "getEquipped" : "getSelected") + kind.operation);
            if (premium && kind == Kind.PETS) {
                initPetData = method(playerManager, "addPetDataIfAbsent", cosmetic);
                getPetData = method(playerManager, "getPetData", cosmetic);
                petLore = method(type("utils.cosmetics.pets.PetMessages"), "getLore",
                        Player.class, getPetData.getReturnType(), List.class);
            } else {
                initPetData = null;
                getPetData = null;
                petLore = null;
            }
            if (premium) {
                requirement = method(cosmetic, "checkRequirement", playerManager);
                equip = method(cosmetic, "equip", playerManager);
                unequip = method(cosmetic, "unequip", playerManager);
            } else {
                String managerName = kind == Kind.SUITS ? "cosmetics.suits.SuitManager" : kind.typePath + "Manager";
                requirement = method(type(managerName), "checkRequirement", Player.class, cosmetic);
                if (kind == Kind.SUITS) {
                    Class<?> armor = type("utils.EnumArmorType");
                    equip = method(playerManager, "equipSuitEquipment", armor, cosmetic);
                    unequip = method(playerManager, "unequipSuitEquipment", armor);
                } else {
                    equip = method(playerManager, "equip" + kind.operation, cosmetic);
                    unequip = method(playerManager, "unequip" + kind.operation);
                }
            }
        }

        void collect(List<Entry> all) {
            boolean suit = kind == Kind.SUITS;
            List<?> types = list(invoke(method(cosmetic, suit ? "values" : "enabled"), null));
            Method id = method(cosmetic, "getName");
            Method label = method(cosmetic, "getDisplayName");
            Method permission = method(cosmetic, "getPermission");
            Method rarity = method(cosmetic, "getRarity");
            Method locked = method(cosmetic, premium ? "getLockedLore" : "getLore");
            Method unlocked = premium ? method(cosmetic, "getUnlockedLore") : locked;
            Method stack = optionalMethod(cosmetic, "getItemStack");
            Method material = optionalMethod(cosmetic, "getMaterialHead");
            if (material == null) {
                material = optionalMethod(cosmetic, "getMaterial");
            }
            for (Object nativeType : types) {
                if (suit && !(Boolean) read(premium ? nativeType : read(nativeType, "getType"), "isEnabled")) {
                    continue;
                }
                String display = (String) invoke(label, nativeType);
                ItemStack icon;
                if (kind == Kind.BANNERS) {
                    // GadgetsMenu uses this stack when equipping or restoring a banner on join.
                    ItemStack equipment = (ItemStack) invoke(stack, nativeType);
                    ItemMeta meta = equipment.getItemMeta();
                    Items.hideBannerPatterns(meta);
                    equipment.setItemMeta(meta);
                }
                if (material != null) {
                    icon = materialIcon(invoke(material, nativeType), display);
                } else if (kind == Kind.BANNERS) {
                    // The equipment stack carries movement protection. Build the menu icon from its design.
                    icon = materialIcon(bannerMaterial(read(nativeType, "getGPatterns")), display);
                } else {
                    icon = ((ItemStack) invoke(stack, nativeType)).clone();
                }
                List<String> lockedLore = coloredLore(invoke(locked, nativeType));
                List<String> unlockedLore = premium ? coloredLore(invoke(unlocked, nativeType)) : lockedLore;
                all.add(new Entry(this, nativeType, (String) invoke(id, nativeType),
                        (String) invoke(permission, nativeType), display,
                        (String) read(invoke(rarity, nativeType), "getName"), icon, lockedLore, unlockedLore));
            }
        }

        List<String> petLore(Player player, Object nativeType, List<String> lines) {
            Object manager = callPlugin(getPlayerManager, player);
            if (manager == null) {
                return Collections.emptyList();
            }
            invoke(initPetData, manager, nativeType);
            Object data = invoke(getPetData, manager, nativeType);
            return coloredLore(invoke(petLore, null, player, data, lines));
        }
    }

    private Object bannerMaterial(Object patterns) {
        try {
            return materialType.getConstructor(type("utils.cosmetics.banners.GPatterns")).newInstance(patterns);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create GadgetsMenu's banner icon", e);
        }
    }

    private ItemStack materialIcon(Object material, String name) {
        return (ItemStack) invoke(item, null, name, material);
    }

    private Class<?> optionalType(String name) {
        try {
            return Class.forName(ROOT + name, false, loader);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private Class<?> type(String name) {
        Class<?> clazz = optionalType(name);
        if (clazz == null) {
            throw new IllegalStateException("Missing GadgetsMenu class " + name);
        }
        return clazz;
    }

    private static Method optionalMethod(Class<?> type, String name, Class<?>... parameters) {
        try {
            return type.getMethod(name, parameters);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static Method method(Class<?> type, String name, Class<?>... parameters) {
        Method method = optionalMethod(type, name, parameters);
        if (method == null) {
            throw new IllegalStateException("Missing GadgetsMenu method " + type.getName() + "." + name);
        }
        return method;
    }

    private static Object read(Object object, String getter) {
        return invoke(method(object.getClass(), getter), object);
    }

    private static List<?> list(Object value) {
        return (List<?>) value;
    }

    private static List<String> coloredLore(Object value) {
        if (value == null) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (Object line : list(value)) {
            result.add(ChatColor.translateAlternateColorCodes('&', (String) line));
        }
        return Collections.unmodifiableList(result);
    }

    // getMethod on the main plugin class also resolves unrelated WorldGuard return types.
    // A descriptor-based lookup works when the optional dependency is absent.
    private static MethodHandle pluginMethod(Plugin plugin, String name, Class<?> result, Class<?>... args) {
        try {
            return MethodHandles.publicLookup().findStatic(plugin.getClass(), name, MethodType.methodType(result, args));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Missing GadgetsMenu method " + name, e);
        }
    }

    private static Object callPlugin(MethodHandle method, Object... args) {
        try {
            return method.invokeWithArguments(args);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("GadgetsMenu call failed: " + method, e);
        }
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException | InvocationTargetException e) {
            Throwable cause = e instanceof InvocationTargetException ? e.getCause() : e;
            throw new IllegalStateException("GadgetsMenu call failed: " + method, cause);
        }
    }
}
