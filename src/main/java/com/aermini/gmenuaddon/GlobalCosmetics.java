package com.aermini.gmenuaddon;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;

final class GlobalCosmetics implements Listener {
    private enum Visual {
        SANTA_HAT("hat", "sdlm", 4),
        GRAVITY_RUNES("gadget", "ylfw", 1),
        CLOUD("gadget", "ydd", 4),
        RAIN_CLOUD("gadget", "dyyj", 4),
        DIGITS("gadget", "666", 4),
        BALLOON("gadget", "qq", 4),
        HERO("cloak", "yxpf", 5),
        BAT("cloak", "bfzy", 7),
        BUTTERFLY("cloak", "hdcb", 7),
        REDSTONE("cloak", "hscb", 7),
        FLAME("cloak", "hycb", 7),
        PHOENIX("cloak", "hfhzy", 4),
        MYSTICAL("head", "dfs", 2),
        FOOT_TRAIL("foot", null, 4),
        PARTICLE_HALO("head", null, 2);

        final String group;
        final String id;
        final int period;

        Visual(String group, String id, int period) {
            this.group = group;
            this.id = id;
            this.period = period;
        }

        static Visual forItem(String group, String id) {
            for (Visual visual : values()) {
                if (visual.group.equals(group) && id.equals(visual.id)) return visual;
            }
            return null;
        }

        boolean usesNativeFrame() {
            return this == HERO || this == BAT || this == MYSTICAL;
        }
    }

    private static final class Animation {
        int age;
        boolean moved;
        Runnable nativeFrame;
    }

    private static final class PendingLoad {
        AddonMenu menu;
        final Map<Integer, Runnable> buttons = new HashMap<>();
        final Map<String, String> edits = new HashMap<>();

        void watch(AddonMenu shown, int slot, Runnable redraw) {
            if (menu != shown) {
                buttons.clear();
                menu = shown;
            }
            buttons.put(slot, redraw);
        }
    }

    static final class Entry {
        private final String group;
        private final String id;
        private final String name;
        private final String permission;
        private final String description;
        private final String introduction;
        private final ItemStack icon;
        private final int shopPage;
        private final int shopPosition;
        private final Visual visual;
        private final NativeParticles.Effect particle;
        private final FootTrails footTrail;

        private Entry(String group, String id, ConfigurationSection item, NativeParticles.Effect particle) {
            this.group = group;
            this.id = id;
            name = item.getString("name", id);
            permission = item.getString("permission", "").trim();
            description = item.getString("desc1", "");
            introduction = item.getString("desc2", "");
            icon = Items.icon(item, new ItemStack(Material.PAPER));
            shopPage = item.getInt("shop.page");
            shopPosition = item.getInt("shop.position");
            this.particle = particle;
            footTrail = "foot".equals(group) ? FootTrails.forId(id) : null;
            if (footTrail != null) visual = Visual.FOOT_TRAIL;
            else if (particle != null) visual = Visual.PARTICLE_HALO;
            else visual = Visual.forItem(group, id);
        }

        String getGroup() { return group; }
        String getId() { return id; }
        String getName() { return name; }
        String getPermission() { return permission; }

        long shopIndex(int pageSize) {
            if (shopPage < 1 || shopPosition < 1 || shopPosition > pageSize) return -1;
            return (shopPage - 1L) * pageSize + shopPosition - 1;
        }
    }

    private static final DateTimeFormatter EXPIRY_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private final JavaPlugin plugin;
    private final CosmeticStateStore store;
    private final Plugin gadgetsMenu;
    private final ClassicCloaks classic;
    private final NativeParticles nativeParticles;
    private ConfigurationSection main;
    private ConfigurationSection sub;
    private YamlConfiguration messages;
    private Map<String, Map<String, Entry>> groups;
    // Store stable identifiers independently of this server's currently available definitions.
    private final Map<UUID, Map<String, String>> wearing = new HashMap<>();
    private final Map<UUID, Map<Entry, Animation>> animations = new HashMap<>();
    private final Map<UUID, PendingLoad> loading = new HashMap<>();
    private BukkitTask particles;
    private int hatFrameTick;
    private boolean useLuckPerms;
    private long nextLoadWarning;

    GlobalCosmetics(JavaPlugin plugin, CosmeticStateStore store, AddonSettings settings) {
        this.plugin = plugin;
        this.store = store;
        gadgetsMenu = Bukkit.getPluginManager().getPlugin("GadgetsMenu");
        ClassicCloaks nativeFrames = null;
        try {
            nativeFrames = new ClassicCloaks(gadgetsMenu);
        } catch (IllegalStateException | LinkageError unavailable) {
            plugin.getLogger().log(Level.WARNING, "无法加载英雄披风、蝙蝠之翼和大法师的原版效果", unavailable);
        }
        classic = nativeFrames;
        NativeParticles availableParticles = null;
        try {
            availableParticles = new NativeParticles(gadgetsMenu);
        } catch (IllegalStateException | LinkageError unavailable) {
            plugin.getLogger().log(Level.WARNING, "无法加载 GadgetsMenu 原版粒子光环", unavailable);
        }
        nativeParticles = availableParticles;
        useLuckPerms = Bukkit.getPluginManager().isPluginEnabled("LuckPerms");
        reload(settings);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        restoreOnline();
    }

    void reload(AddonSettings settings) {
        Map<String, Map<String, Entry>> next = new LinkedHashMap<>();
        for (Map.Entry<String, YamlConfiguration> file : settings.globals.entrySet()) {
            String group = file.getKey().toLowerCase(Locale.ROOT);
            Map<String, Entry> items = new LinkedHashMap<>();
            for (String key : file.getValue().getKeys(false)) {
                ConfigurationSection item = file.getValue().getConfigurationSection(key);
                if (item == null) continue;
                String particleId = item.getString("native-particle", "").trim();
                NativeParticles.Effect effect = null;
                if (!particleId.isEmpty()) {
                    if (nativeParticles == null) continue;
                    effect = nativeParticles.resolve(particleId);
                    if (effect == null) {
                        plugin.getLogger().warning("global/" + group + ".yml: unknown native-particle " + particleId + " for " + key);
                        continue;
                    }
                }
                Entry entry = new Entry(group, key, item, effect);
                if (entry.visual != null && entry.visual.usesNativeFrame() && classic == null) continue;
                if (entry.permission.isEmpty()) {
                    plugin.getLogger().warning("global/" + group + ".yml: missing permission for " + key);
                    continue;
                }
                items.put(key, entry);
            }
            next.put(group, items);
        }
        groups = next;
        animations.clear();
        main = settings.gui.getConfigurationSection("mainpage");
        sub = settings.gui.getConfigurationSection("subgui");
        messages = settings.messages;
    }

    List<Entry> entries(String group) {
        return new ArrayList<>(groups.getOrDefault(group.toLowerCase(Locale.ROOT), Collections.emptyMap()).values());
    }

    void restoreOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) restore(player.getUniqueId());
    }

    private void restore(UUID uuid) {
        PendingLoad request = new PendingLoad();
        loading.put(uuid, request);
        load(uuid, request);
    }

    private void load(UUID uuid, PendingLoad request) {
        if (loading.get(uuid) != request) return;
        store.load(uuid).whenComplete((saved, failure) -> {
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    // A reset, quit/rejoin or backend switch supersedes this read.
                    if (loading.get(uuid) != request) return;
                    if (failure != null) {
                        long now = System.currentTimeMillis();
                        if (now >= nextLoadWarning) {
                            nextLoadWarning = now + 30000;
                            plugin.getLogger().log(Level.WARNING, "GLOBAL restoration failed; retrying in 30 seconds", failure);
                        }
                        Bukkit.getScheduler().runTaskLater(plugin, () -> load(uuid, request), 600L);
                        return;
                    }
                    loading.remove(uuid);
                    // Keep clicks made while loading, including groups explicitly unequipped.
                    Map<String, String> equipped = new HashMap<>(saved);
                    request.edits.forEach((group, id) -> updateGroup(equipped, group, id));
                    setWearing(uuid, equipped);
                    if (request.menu != null) {
                        Player player = Bukkit.getPlayer(uuid);
                        if (player != null && request.menu.isOpenFor(player)) {
                            request.buttons.values().forEach(Runnable::run);
                        }
                    }
                });
            } catch (IllegalPluginAccessException disabled) {
                // Bukkit declines callbacks after onDisable; no player state needs restoring then.
                if (plugin.isEnabled()) throw disabled;
            }
        });
    }

    private void setWearing(UUID uuid, Map<String, String> equipped) {
        Map<Entry, Animation> active = animations.get(uuid);
        if (active != null) {
            active.keySet().removeIf(entry -> !entry.id.equals(equipped.get(entry.group)));
            if (active.isEmpty()) animations.remove(uuid);
        }
        if (equipped.isEmpty()) {
            wearing.remove(uuid);
            stopIfEmpty();
        } else {
            wearing.put(uuid, equipped);
            if (particles == null) {
                hatFrameTick = 0;
                particles = Bukkit.getScheduler().runTaskTimer(plugin, this::render, 1L, 1L);
            }
        }
    }

    private void changeGroup(UUID uuid, String group, String id) {
        PendingLoad pending = loading.get(uuid);
        if (pending != null) pending.edits.put(group, id);
        Map<String, String> equipped = wearing.computeIfAbsent(uuid, ignored -> new HashMap<>());
        updateGroup(equipped, group, id);
        setWearing(uuid, equipped);
        save(uuid, group, id);
    }

    private static void updateGroup(Map<String, String> equipped, String group, String id) {
        if (id == null) equipped.remove(group);
        else equipped.put(group, id);
    }

    private void save(UUID uuid, String group, String id) {
        store.save(uuid, group, id).whenComplete((unused, failure) -> {
            if (failure != null) plugin.getLogger().log(Level.SEVERE, "Could not save GLOBAL cosmetics for " + uuid, failure);
        });
    }

    void open(Player player) {
        if (main == null || sub == null) {
            return;
        }
        AddonMenu menu = new AddonMenu(player, size(main, 27), main.getString("title", "特效系统"));
        for (String group : main.getKeys(false)) {
            ConfigurationSection button = main.getConfigurationSection(group);
            if (button == null) continue;
            Runnable action;
            if ("close".equals(group)) action = player::closeInventory;
            else if ("cancel".equals(group)) action = () -> cancel(player, menu);
            else action = () -> openGroup(player, group, 0);
            button(menu, button.getInt("slot", -1), button, action);
        }
        menu.open(player);
    }

    private void openGroup(Player player, String group, int requestedPage) {
        int baseSize = size(sub, 36);
        List<Integer> slots = Items.slots(sub, "slots", baseSize);
        // Insert a display row below the existing items, shifting any lower controls with it.
        boolean expand = "head".equals(group) && baseSize < 54 && !slots.isEmpty();
        int newRow = expand ? (Collections.max(slots) / 9 + 1) * 9 : baseSize;
        int size = expand ? baseSize + 9 : baseSize;
        if (expand) {
            for (int column = 1; column <= 7; column++) slots.add(newRow + column);
        }
        ConfigurationSection groupButton = main.getConfigurationSection(group);
        Map<String, Integer> controls = new HashMap<>();
        for (String control : Arrays.asList("groupitem", "tomain", "cancel", "close")) {
            int slot = sub.getInt(control + ".slot", -1);
            if (expand && slot >= newRow && slot < baseSize) slot += 9;
            controls.put(control, slot);
        }
        slots.removeAll(controls.values());
        List<Entry> items = entries(group);
        int previous = -1;
        int next = -1;
        if (items.size() > slots.size()) {
            // Use empty slots first. Custom layouts can allocate all remaining slots to items.
            List<Integer> navigation = new ArrayList<>();
            for (int i = size - 1; i >= 0 && navigation.size() < 2; i--) {
                if (!controls.containsValue(i) && !slots.contains(i)) navigation.add(i);
            }
            while (navigation.size() < 2 && slots.size() > 1) {
                navigation.add(slots.remove(slots.size() - 1));
            }
            if (navigation.size() < 2 || slots.isEmpty()) {
                return;
            }
            previous = Collections.min(navigation);
            next = Collections.max(navigation);
        }
        int pages = slots.isEmpty() ? 1 : Math.max(1, (items.size() + slots.size() - 1) / slots.size());
        int page = Math.min(Math.max(0, requestedPage), pages - 1);
        String title = sub.getString("title", "{groupname} ({page}/{total})")
                .replace("{groupname}", groupButton.getString("name", group))
                .replace("{page}", String.valueOf(page + 1)).replace("{total}", String.valueOf(pages));
        AddonMenu menu = new AddonMenu(player, size, title);
        menu.set(controls.get("groupitem"), buttonIcon(groupButton), null);
        button(menu, controls.get("tomain"), sub.getConfigurationSection("tomain"), () -> open(player));
        button(menu, controls.get("close"), sub.getConfigurationSection("close"), player::closeInventory);
        button(menu, controls.get("cancel"), sub.getConfigurationSection("cancel"), () -> cancel(player, menu));
        for (int i = 0; i < slots.size() && page * slots.size() + i < items.size(); i++) {
            Entry entry = items.get(page * slots.size() + i);
            setButton(menu, slots.get(i), player, entry, sub.getConfigurationSection("global"));
        }
        if (page > 0) menu.set(previous, arrow("&e上一页"), () -> openGroup(player, group, page - 1));
        if (page + 1 < pages) menu.set(next, arrow("&e下一页"), () -> openGroup(player, group, page + 1));
        menu.open(player);
    }

    private static int size(ConfigurationSection section, int fallback) {
        int value = section.getInt("slot", fallback);
        return value >= 9 && value <= 54 && value % 9 == 0 ? value : fallback;
    }

    private static void button(AddonMenu menu, int slot, ConfigurationSection config, Runnable action) {
        if (config != null) menu.set(slot, buttonIcon(config), action);
    }

    private static ItemStack buttonIcon(ConfigurationSection config) {
        return Items.label(Items.icon(config, new ItemStack(Material.PAPER)),
                config.getString("name"), config.getStringList("lore"));
    }

    private static ItemStack arrow(String label) {
        return Items.label(new ItemStack(Material.ARROW), label, Collections.emptyList());
    }

    void setButton(AddonMenu menu, int slot, Player player, Entry entry, ConfigurationSection style) {
        UUID uuid = player.getUniqueId();
        boolean unlocked = player.hasPermission(entry.permission);
        boolean equipped = unlocked && entry.visual != null && selected(uuid, entry);
        menu.set(slot, shopIcon(player, entry, style, unlocked), equipped, () -> toggle(player, entry, menu));
        PendingLoad pending = loading.get(uuid);
        if (pending != null) {
            pending.watch(menu, slot, () -> setButton(menu, slot, player, entry, style));
        }
    }

    private ItemStack shopIcon(Player player, Entry entry, ConfigurationSection style, boolean unlocked) {
        ItemStack icon = Items.shopIcon(entry.icon, unlocked, style);
        String expiry = unlocked ? expiry(player, entry.permission) : "未解锁";
        String title = style == null ? "{name}" : style.getString("name", "{name}");
        List<String> lore = new ArrayList<>();
        if (style != null) {
            for (String line : style.getStringList("lore")) lore.add(format(line, entry, expiry));
        }
        return Items.label(icon, format(title, entry, expiry), lore);
    }

    private static String format(String text, Entry entry, String expiry) {
        return text.replace("{name}", entry.name).replace("{desc1}", entry.description)
                .replace("{desc2}", entry.introduction).replace("{exptime}", expiry);
    }

    private String expiry(Player player, String permission) {
        if (useLuckPerms) {
            try {
                Instant until = GlobalPermissionExpiry.lookup(player, permission);
                if (until != null) return EXPIRY_FORMAT.format(until);
            } catch (LinkageError | IllegalStateException unavailable) {
                // Older LuckPerms releases and Bukkit attachments may not expose an expiry.
                useLuckPerms = false;
                plugin.getLogger().warning("LuckPerms expiry lookup unavailable: " + unavailable.getMessage());
            }
        }
        return "永久";
    }

    void toggle(Player player, Entry entry, AddonMenu menu) {
        // The menu may still reference a definition from before a configuration reload.
        if (groups.getOrDefault(entry.group, Collections.emptyMap()).get(entry.id) != entry) return;
        UUID uuid = player.getUniqueId();
        if (!player.hasPermission(entry.permission) || entry.visual == null) return;
        if (selected(uuid, entry)) {
            changeGroup(uuid, entry.group, null);
            menu.closeIfOpen(player);
            return;
        }
        changeGroup(uuid, entry.group, entry.id);
        GameMessages.send(messages, player, "use", entry.name, "");
        menu.closeIfOpen(player);
    }

    void reset(Player player) {
        UUID uuid = player.getUniqueId();
        loading.remove(uuid);
        setWearing(uuid, Collections.emptyMap());
        save(uuid, null, null);
    }

    private boolean selected(UUID uuid, Entry entry) {
        return entry.id.equals(wearing.getOrDefault(uuid, Collections.emptyMap()).get(entry.group));
    }

    private void cancel(Player player, AddonMenu menu) {
        reset(player);
        GameMessages.send(messages, player, "cancel", "", "");
        menu.closeIfOpen(player);
    }

    private void render() {
        boolean drawHats = hatFrameTick == 0;
        hatFrameTick = (hatFrameTick + 1) % 4;
        Iterator<Map.Entry<UUID, Map<String, String>>> iterator = wearing.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Map<String, String>> equipped = iterator.next();
            Player owner = Bukkit.getPlayer(equipped.getKey());
            if (owner == null) {
                animations.remove(equipped.getKey());
                iterator.remove();
                continue;
            }
            if (owner.isDead()) continue;
            for (Map.Entry<String, String> slot : equipped.getValue().entrySet()) {
                Entry entry = groups.getOrDefault(slot.getKey(), Collections.emptyMap()).get(slot.getValue());
                if (entry == null || entry.visual == null) continue;
                if (entry.visual == Visual.SANTA_HAT && !drawHats) continue;
                if (!owner.hasPermission(entry.permission)) continue;
                if (entry.visual == Visual.SANTA_HAT) drawSantaHat(owner);
                else if (entry.visual == Visual.GRAVITY_RUNES) drawGravityRunes(owner);
                else tickAnimation(owner, entry);
            }
        }
        stopIfEmpty();
    }

    private void tickAnimation(Player owner, Entry entry) {
        Map<Entry, Animation> active = animations.computeIfAbsent(owner.getUniqueId(), uuid -> new HashMap<>());
        Animation animation = active.computeIfAbsent(entry, key -> new Animation());
        Visual visual = entry.visual;
        int age = animation.age++;
        if (age % visual.period != 0) return;
        if (visual == Visual.FOOT_TRAIL) {
            Location feet = owner.getLocation();
            entry.footTrail.draw(feet, nearbyViewers(owner, feet), age);
            return;
        }
        if (entry.particle != null) {
            if (animation.nativeFrame == null) animation.nativeFrame = entry.particle.bind(owner);
            animation.nativeFrame.run();
            return;
        }
        if ("gadget".equals(visual.group)) {
            Location eye = owner.getEyeLocation();
            List<Player> viewers = nearbyViewers(owner, eye);
            if (viewers.isEmpty()) return;
            switch (visual) {
                case CLOUD:
                case RAIN_CLOUD: CloudToys.draw(eye, viewers, age, visual == Visual.RAIN_CLOUD); break;
                case DIGITS: BalloonAndDigits.drawDigits(eye, viewers, age); break;
                case BALLOON: BalloonAndDigits.drawBalloon(eye, viewers, age); break;
                default: throw new AssertionError(visual);
            }
            return;
        }
        // Native cloak shapes skip the next frame after movement. The phoenix follows its wearer in flight.
        if (animation.moved && visual != Visual.PHOENIX) {
            animation.moved = false;
            return;
        }
        if (visual.usesNativeFrame()) {
            if (animation.nativeFrame == null) {
                switch (visual) {
                    case HERO: animation.nativeFrame = classic.hero(owner); break;
                    case BAT: animation.nativeFrame = classic.bat(owner); break;
                    case MYSTICAL: animation.nativeFrame = classic.mystical(owner); break;
                    default: throw new AssertionError(visual);
                }
            }
            animation.nativeFrame.run();
            return;
        }
        Location feet = owner.getLocation();
        List<Player> viewers = ClassicCloaks.wingViewers(gadgetsMenu, owner, feet);
        switch (visual) {
            case BUTTERFLY: AngelWings.BUTTERFLY.draw(feet, viewers); break;
            case REDSTONE: AngelWings.REDSTONE.draw(feet, viewers); break;
            case FLAME: AngelWings.FLAME.draw(feet, viewers); break;
            case PHOENIX: PhoenixWings.draw(feet, viewers, age); break;
            default: throw new AssertionError(visual);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onMove(PlayerMoveEvent event) {
        Map<Entry, Animation> active = animations.get(event.getPlayer().getUniqueId());
        if (active == null) return;
        Location from = event.getFrom(), to = event.getTo();
        if (to != null && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
            for (Animation animation : active.values()) animation.moved = true;
        }
    }

    private void stopIfEmpty() {
        if (wearing.isEmpty() && particles != null) {
            particles.cancel();
            particles = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        restore(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        loading.remove(uuid);
        setWearing(uuid, Collections.emptyMap());
    }

    void shutdown() {
        loading.clear();
        wearing.clear();
        animations.clear();
        stopIfEmpty();
        HandlerList.unregisterAll(this);
    }

    private static List<Player> nearbyViewers(Player wearer, Location base) {
        List<Player> viewers = new ArrayList<>();
        for (Player viewer : base.getWorld().getPlayers()) {
            if (viewer.canSee(wearer) && viewer.getLocation().distanceSquared(base) <= 32 * 32) viewers.add(viewer);
        }
        return viewers;
    }

    private static void drawGravityRunes(Player wearer) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int count = 2 * (random.nextInt(2) + random.nextInt(2));
        if (count == 0) return;
        Location center = wearer.getLocation().add(0, wearer.getEyeHeight() * 0.55, 0);
        List<Player> viewers = nearbyViewers(wearer, center);
        if (viewers.isEmpty()) return;
        // Legacy glyphs finish 1.2 blocks below the anchor.
        Location anchor = center.add(0, 1.2, 0);
        for (int i = 0; i < count; i++) sendGravityRune(viewers, anchor, random);
    }

    @SuppressWarnings("deprecation")
    private static void sendGravityRune(List<Player> viewers, Location anchor, ThreadLocalRandom random) {
        float x, y, z;
        // Rejection sampling gives every point in the six-block ball the same density.
        do {
            x = (float) random.nextDouble(-6, 6);
            y = (float) random.nextDouble(-6, 6);
            z = (float) random.nextDouble(-6, 6);
        } while (x * x + y * y + z * z > 36);

        // The visible glyph starts at anchor + offset; compensate for the raised anchor.
        for (Player viewer : viewers) {
            viewer.spigot().playEffect(anchor, Effect.FLYING_GLYPH, 0, 0, x, y - 1.2F, z, 1.0F, 0, 32);
        }
    }

    private static void drawSantaHat(Player wearer) {
        Location base = wearer.getEyeLocation().add(0, 0.28, 0);
        List<Player> viewers = nearbyViewers(wearer, base);
        if (viewers.isEmpty()) return;
        double yaw = Math.toRadians(base.getYaw());
        double sideX = Math.cos(yaw);
        double sideZ = Math.sin(yaw);
        for (int layer = 0; layer < 5; layer++) {
            double radius = 0.32 - 0.056 * layer;
            double bend = 0.018 * layer * layer;
            int points = 12 - 2 * layer;
            for (int i = 0; i < points; i++) {
                double angle = (2 * Math.PI * i / points) + layer * 0.23;
                Location point = base.clone().add(sideX * bend + Math.cos(angle) * radius,
                        layer * 0.105, sideZ * bend + Math.sin(angle) * radius);
                dust(viewers, point, layer == 0);
            }
        }
        dust(viewers, base.add(sideX * 0.36, 0.38, sideZ * 0.36), true);
    }

    @SuppressWarnings("deprecation")
    private static void dust(List<Player> viewers, Location point, boolean white) {
        for (Player viewer : viewers) {
            viewer.spigot().playEffect(point, Effect.COLOURED_DUST, 0, 0,
                    1.0F, white ? 1.0F : 0.0F, white ? 1.0F : 0.0F, 1.0F, 0, 32);
        }
    }
}
