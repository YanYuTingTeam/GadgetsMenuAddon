package com.aermini.gmenuaddon;

import com.aermini.gmenuaddon.nms.NmsVersion;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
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
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;

public final class GadgetsMenuAddon extends JavaPlugin implements Listener {
    private AddonSettings settings;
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
        saveDefaultConfig();
        try {
            AddonSettings.upgradeMessages(getDataFolder());
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "无法补充 messages.yml 中的重载提示", e);
        }
        for (String path : Arrays.asList("gui.yml", "messages.yml", "database.yml", "global/hat.yml", "global/gadget.yml",
                "global/cloak.yml", "global/head.yml", "global/foot.yml", "extra/foot.yml", "gadgetsmenu/banners.yml",
                "gadgetsmenu/cloaks.yml", "gadgetsmenu/emotes.yml", "gadgetsmenu/gadgets.yml", "gadgetsmenu/hats.yml",
                "gadgetsmenu/particles.yml", "gadgetsmenu/pets.yml", "gadgetsmenu/suits.yml")) {
            if (!new File(getDataFolder(), path).isFile()) saveResource(path, false);
        }
        try {
            AddonSettings.upgradeGlobalEffects(getDataFolder());
            AddonSettings.upgradeExtraFoot(getDataFolder());
            settings = new AddonSettings(getDataFolder());
        } catch (IOException e) {
            throw new IllegalStateException("无法加载附属插件配置", e);
        }
        nativeMenu = new NativeGadgets(this);
        stateStore = new CosmeticStateStore(this, settings.database);
        purchases = new ShopPurchases(this);
        global = new GlobalCosmetics(this, stateStore, settings);
        extraTrails = new ExtraTrailEquipment(this, stateStore);
        extraTrails.reload(new ExtraFootprints(settings.extraFoot), settings);
        extraTrails.restoreOnline();
        shop = new CosmeticShop(this, nativeMenu, global, extraTrails, purchases, settings);
        petNames = new PetNames(this, nativeMenu);
        getServer().getPluginManager().registerEvents(this, this);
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
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                AddonSettings next = new AddonSettings(directory);
                onMainThread(() -> prepareReload(sender, next));
            } catch (IOException | RuntimeException e) {
                onMainThread(() -> reloadFailed(sender, e));
            }
        });
    }

    private void prepareReload(CommandSender sender, AddonSettings next) {
        try {
            NativeGadgets nextNative = new NativeGadgets(this);
            ExtraFootprints nextExtra = new ExtraFootprints(next.extraFoot);
            CosmeticShop nextShop = new CosmeticShop(this, nextNative, global, extraTrails, purchases, next);
            stateStore.reconfigure(next.database).whenComplete((changed, error) -> onMainThread(() -> {
                if (error != null) {
                    reloadFailed(sender, error);
                    return;
                }
                closeMenus();
                global.reload(next);
                extraTrails.reload(nextExtra, next);
                settings = next;
                nativeMenu = nextNative;
                shop = nextShop;
                petNames.reload(nextNative);
                if (changed) {
                    global.restoreOnline();
                    extraTrails.restoreOnline();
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
        if (!(event.getPlayer() instanceof Player) || !nativeMenu.isMainMenu(event)) return;
        event.setCancelled(true);
        Player player = (Player) event.getPlayer();
        if (openingShop.add(player.getUniqueId())) {
            getServer().getScheduler().runTask(this, () -> {
                openingShop.remove(player.getUniqueId());
                if (player.isOnline()) shop.open(player);
            });
        }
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
        if (extraTrails != null) extraTrails.close();
        if (purchases != null) purchases.shutdown();
        if (stateStore != null) stateStore.close();
        openingShop.clear();
        closeMenus();
    }

    private void closeMenus() {
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof AddonMenu) player.closeInventory();
        }
    }
}
