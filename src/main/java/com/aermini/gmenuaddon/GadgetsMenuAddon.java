package com.aermini.gmenuaddon;

import com.aermini.gmenuaddon.nms.NmsVersion;
import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;

public final class GadgetsMenuAddon extends JavaPlugin implements Listener {
    private AddonSettings settings;
    private Plugin gadgetsMenu;
    private NativeGadgets nativeMenu;
    private PetNames petNames;
    private GlobalCosmetics global;
    private ExtraTrailEquipment extraTrails;
    private CosmeticShop shop;
    private ShopPurchases purchases;
    private CosmeticStateStore stateStore;
    private boolean reloading;
    private volatile boolean stopping;
    private final Set<UUID> openingShop = new HashSet<>();

    @Override
    public void onEnable() {
        stopping = false;
        reloading = false;
        getLogger().info("NMS " + NmsVersion.detect(getServer()));
        gadgetsMenu = getServer().getPluginManager().getPlugin("GadgetsMenu");
        if (gadgetsMenu != null && !gadgetsMenu.isEnabled()) gadgetsMenu = null;
        try {
            AddonSettings.upgradeMessages(getDataFolder());
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "无法补充 messages.yml 中的重载提示", e);
        }
        saveMissing("gui.yml", "messages.yml", "database.yml", "global/hat.yml", "global/gadget.yml",
                "global/cloak.yml", "global/head.yml", "global/foot.yml");
        try {
            AddonSettings.upgradeGlobalEffects(getDataFolder());
            if (gadgetsMenu != null) {
                saveDefaultConfig();
                saveMissing("extra/foot.yml", "gadgetsmenu/banners.yml", "gadgetsmenu/cloaks.yml", "gadgetsmenu/emotes.yml",
                        "gadgetsmenu/gadgets.yml", "gadgetsmenu/hats.yml", "gadgetsmenu/particles.yml",
                        "gadgetsmenu/pets.yml", "gadgetsmenu/suits.yml");
                AddonSettings.upgradeExtraFoot(getDataFolder());
            }
            settings = new AddonSettings(getDataFolder(), gadgetsMenu != null);
        } catch (IOException e) {
            throw new IllegalStateException("无法加载附属插件配置", e);
        }
        stateStore = new CosmeticStateStore(this, settings.database);
        global = new GlobalCosmetics(this, stateStore, settings, gadgetsMenu);
        if (gadgetsMenu != null) {
            nativeMenu = new NativeGadgets(this);
            purchases = new ShopPurchases(this);
            extraTrails = new ExtraTrailEquipment(this, stateStore);
            extraTrails.reload(new ExtraFootprints(settings.extraFoot), settings);
            extraTrails.restoreOnline();
            shop = new CosmeticShop(this, nativeMenu, global, extraTrails, purchases, settings);
            petNames = new PetNames(this, nativeMenu);
        } else {
            getLogger().info("已启用独立 GLOBAL 模式，玩家可使用 /lizi open。");
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void saveMissing(String... paths) {
        for (String path : paths) {
            if (!new File(getDataFolder(), path).isFile()) saveResource(path, false);
        }
    }

    @Override
    public FileConfiguration getConfig() {
        return settings == null ? super.getConfig() : settings.config;
    }

    void sendMessage(CommandSender recipient, String key, String name, String color) {
        GameMessages.send(settings.messages, recipient, key, name, color);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if ("gadgetsmenuaddon".equalsIgnoreCase(cmd.getName())) {
            if (!sender.hasPermission("gadgetsmenuaddon.reload")) {
                sendMessage(sender, "no-permission", "", "");
            } else if (args.length != 1 || !"reload".equalsIgnoreCase(args[0])) {
                sendMessage(sender, "reload-usage", "", "");
            } else if (reloading) {
                sendMessage(sender, "reload-busy", "", "");
            } else {
                reload(sender);
            }
        } else if (args.length == 1 && "open".equalsIgnoreCase(args[0]) && sender instanceof Player) {
            global.open((Player) sender);
        } else {
            sendMessage(sender, "lizitip", "", "");
        }
        return true;
    }

    private void reload(CommandSender sender) {
        reloading = true;
        File directory = getDataFolder();
        boolean withShop = gadgetsMenu != null;
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                AddonSettings next = new AddonSettings(directory, withShop);
                onMainThread(() -> prepareReload(sender, next));
            } catch (IOException | RuntimeException e) {
                onMainThread(() -> reloadFailed(sender, e));
            }
        });
    }

    private void prepareReload(CommandSender sender, AddonSettings next) {
        try {
            NativeGadgets nextNative = gadgetsMenu == null ? null : new NativeGadgets(this);
            ExtraFootprints nextExtra = nextNative == null ? null : new ExtraFootprints(next.extraFoot);
            CosmeticShop nextShop = nextNative == null ? null : new CosmeticShop(this, nextNative, global, extraTrails, purchases, next);
            stateStore.reconfigure(next.database).whenComplete((changed, error) -> onMainThread(() -> {
                if (error != null) {
                    reloadFailed(sender, error);
                    return;
                }
                closeMenus();
                global.reload(next);
                settings = next;
                if (gadgetsMenu != null) {
                    extraTrails.reload(nextExtra, next);
                    nativeMenu = nextNative;
                    shop = nextShop;
                    petNames.reload(nextNative);
                }
                if (changed) {
                    global.restoreOnline();
                    if (extraTrails != null) extraTrails.restoreOnline();
                }
                reloading = false;
                sendMessage(sender, "reload-success", "", "");
            }));
        } catch (RuntimeException e) {
            reloadFailed(sender, e);
        }
    }

    private void onMainThread(Runnable action) {
        if (stopping) return;
        try {
            getServer().getScheduler().runTask(this, action);
        } catch (IllegalPluginAccessException e) {
            if (!stopping) throw e;
        }
    }

    private void reloadFailed(CommandSender sender, Throwable error) {
        reloading = false;
        getLogger().log(Level.WARNING, "重载附属插件配置失败", error);
        sendMessage(sender, "reload-failed", "", "");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (nativeMenu == null || !(event.getPlayer() instanceof Player) || !nativeMenu.isMainMenu(event)) return;
        event.setCancelled(true);
        Player player = (Player) event.getPlayer();
        if (openingShop.add(player.getUniqueId())) {
            getServer().getScheduler().runTask(this, () -> {
                openingShop.remove(player.getUniqueId());
                if (shop != null && player.isOnline()) shop.open(player);
            });
        }
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (event.getPlugin() != gadgetsMenu) return;
        closeMenus();
        stopShop();
        global.bindRenderers(null);
        global.reload(settings);
        getLogger().info("GadgetsMenu 已停用，已切换到独立 GLOBAL 模式。");
    }

    private void stopShop() {
        gadgetsMenu = null;
        nativeMenu = null;
        shop = null;
        if (petNames != null) petNames.close();
        if (extraTrails != null) extraTrails.close();
        if (purchases != null) purchases.shutdown();
        petNames = null;
        extraTrails = null;
        purchases = null;
        openingShop.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (!(holder instanceof AddonMenu)) return;
        boolean allowed = !event.isCancelled();
        event.setCancelled(true);
        if (allowed && event.getWhoClicked() instanceof Player && (event.isLeftClick() || event.isRightClick())
                && !event.isShiftClick() && event.getClick() != org.bukkit.event.inventory.ClickType.DOUBLE_CLICK) {
            ((AddonMenu) holder).click((Player) event.getWhoClicked(), event.getRawSlot(), this);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AddonMenu) event.setCancelled(true);
    }

    @Override
    public void onDisable() {
        stopping = true;
        if (global != null) global.shutdown();
        stopShop();
        if (stateStore != null) stateStore.close();
        closeMenus();
    }

    private void closeMenus() {
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof AddonMenu) player.closeInventory();
        }
    }
}
