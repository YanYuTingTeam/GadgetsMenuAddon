package com.aermini.gmenuaddon;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

final class ShopPurchases {
    enum Result { SUCCESS, PENDING, ALREADY_OWNED, INSUFFICIENT_FUNDS, UNAVAILABLE, FAILED }
    private enum State { CHARGING, PAID, DISPATCHED, SAVING_PERMISSION, REFUND_DUE, REFUNDING }

    private final JavaPlugin plugin;
    private final Path directory;
    private final Map<Path, Order> pending = new HashMap<>();
    private final BukkitTask monitor;

    ShopPurchases(JavaPlugin plugin) {
        this.plugin = plugin;
        directory = plugin.getDataFolder().toPath().resolve("pending-purchases");
        if (Files.isDirectory(directory)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.yml")) {
                for (Path file : files) load(file);
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "读取待处理的商城订单失败", e);
            }
        }
        monitor = plugin.getServer().getScheduler().runTaskTimer(plugin, this::checkPending, 10L, 10L);
    }

    void shutdown() {
        monitor.cancel();
        pending.clear(); // Unsettled records are already on disk.
    }

    static boolean hasPrice(ConfigurationSection item) {
        if (item == null || !item.isConfigurationSection("price")) return false;
        ConfigurationSection price = item.getConfigurationSection("price");
        if (!price.isString("vault") || price.getString("vault").trim().isEmpty()) return false;
        Object value = price.get("amount");
        if (!(value instanceof Number)) return false;
        double amount = ((Number) value).doubleValue();
        return Double.isFinite(amount) && amount > 0;
    }

    boolean canAfford(Player player, ConfigurationSection item) {
        if (!hasPrice(item) || !vaultEnabled()) return false;
        try {
            Economy economy = findEconomy(item.getString("price.vault").trim());
            return economy != null && economy.has(player, item.getDouble("price.amount"));
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "读取商城余额失败", e);
            return false;
        }
    }

    Result buy(Player player, ConfigurationSection item, String permission) {
        return buy(player, item, permission, null);
    }

    // The callback settles a newly pending order only. Immediate results are returned to the caller.
    Result buy(Player player, ConfigurationSection item, String permission, Consumer<Result> onSettled) {
        if (!plugin.getServer().isPrimaryThread() || !player.isOnline() || permission == null
                || !permission.matches("[A-Za-z0-9._-]+")) return Result.UNAVAILABLE;
        if (player.hasPermission(permission)) return Result.ALREADY_OWNED;
        Path file = fileFor(player.getUniqueId(), permission);
        if (pending.containsKey(file) || Files.exists(file)) return Result.PENDING;
        String command = plugin.getConfig().getString("command", "").trim();
        if (command.startsWith("/")) command = command.substring(1).trim();
        if (!hasPrice(item) || !vaultEnabled() || command.isEmpty()) return Result.UNAVAILABLE;
        String currency = item.getString("price.vault").trim();
        double amount = item.getDouble("price.amount");
        Order order = new Order(file, player.getUniqueId(), permission, currency, amount,
                command.replace("{player}", player.getName()).replace("{permission}", permission));
        try {
            Economy economy = findEconomy(currency);
            if (economy == null) return Result.UNAVAILABLE;
            if (!economy.has(player, amount)) return Result.INSUFFICIENT_FUNDS;
            if (player.hasPermission(permission)) return Result.ALREADY_OWNED;
            if (!save(order, State.CHARGING)) return Result.UNAVAILABLE;
            pending.put(file, order);
            EconomyResponse response = economy.withdrawPlayer(player, amount);
            if (response == null) {
                order.callback = onSettled;
                uncertain(order);
                return Result.PENDING;
            }
            if (!response.transactionSuccess()) {
                Result result = economy.has(player, amount) ? Result.FAILED : Result.INSUFFICIENT_FUNDS;
                return finish(order, result);
            }
            if (!save(order, State.PAID)) {
                // Vault confirmed the debit. We can retry the grant in this process even
                // if the older on-disk CHARGING marker would require review after a crash.
                order.state = State.PAID;
                order.callback = onSettled;
                return Result.PENDING;
            }
            Result result = dispatch(order, player);
            if (result == Result.PENDING) order.callback = onSettled;
            return result;
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "商城交易异常 " + file.getFileName(), e);
            if (pending.containsKey(file)) {
                order.callback = onSettled;
                uncertain(order);
                return Result.PENDING;
            }
            return Result.UNAVAILABLE;
        }
    }

    private boolean vaultEnabled() {
        return plugin.getServer().getPluginManager().isPluginEnabled("Vault");
    }

    private Economy findEconomy(String name) {
        for (RegisteredServiceProvider<Economy> service : plugin.getServer().getServicesManager().getRegistrations(Economy.class)) {
            Economy economy = service.getProvider();
            if (name.equals(economy.getName()) && economy.isEnabled()) return economy;
        }
        return null;
    }

    private Result dispatch(Order order, Player player) {
        if (player.hasPermission(order.permission)) return finish(order, Result.SUCCESS);
        if (order.isPermissionSetCommand(player) && plugin.getServer().getPluginManager().isPluginEnabled("LuckPerms")) {
            if (!save(order, State.SAVING_PERMISSION)) return Result.PENDING;
            return grantWithLuckPerms(order, player, false);
        }
        if (!save(order, State.DISPATCHED)) return Result.PENDING;
        boolean accepted = plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), order.command);
        if (player.hasPermission(order.permission)) return finish(order, Result.SUCCESS);
        if (accepted) return Result.PENDING;
        return refundRejectedGrant(order);
    }

    private Result grantWithLuckPerms(Order order, Player player, boolean retry) {
        order.nextAttempt = System.currentTimeMillis() + 30000;
        order.permissionSave = LuckPermsPurchase.grant(player, order.permission);
        if (order.permissionSave == null) {
            if (!retry) return refundRejectedGrant(order);
            // The grant may already have been delivered before a storage failure or restart.
            // Keep the paid order until it can be saved, without a second debit or a refund.
            uncertain(order);
            return Result.PENDING;
        }
        return Result.SUCCESS;
    }

    private Result refundRejectedGrant(Order order) {
        return save(order, State.REFUND_DUE) ? refund(order) : Result.PENDING;
    }

    private Result refund(Order order) {
        if (!vaultEnabled()) return Result.PENDING;
        Economy economy = findEconomy(order.currency);
        if (economy == null || !save(order, State.REFUNDING)) return Result.PENDING;
        OfflinePlayer player = plugin.getServer().getOfflinePlayer(order.player);
        EconomyResponse response = economy.depositPlayer(player, order.amount);
        if (response != null && response.transactionSuccess()) return finish(order, Result.FAILED);
        if (response != null) save(order, State.REFUND_DUE);
        order.nextAttempt = System.currentTimeMillis() + 30000;
        uncertain(order);
        return Result.PENDING;
    }

    private void checkPending() {
        for (Order order : new ArrayList<>(pending.values())) {
            try {
                settle(order);
            } catch (RuntimeException e) {
                if (!order.warned) plugin.getLogger().log(Level.SEVERE, "复核商城订单失败 " + order.file, e);
                uncertain(order);
            }
        }
    }

    private void settle(Order order) {
        long now = System.currentTimeMillis();
        if (order.state == State.REFUND_DUE) {
            if (now >= order.nextAttempt) {
                order.nextAttempt = now + 30000;
                refund(order);
            }
            return;
        }
        if (order.state == State.CHARGING || order.state == State.REFUNDING) return;
        if (order.state == State.SAVING_PERMISSION) {
            if (order.permissionSave != null) {
                if (!order.permissionSave.isDone()) return;
                try {
                    order.permissionSave.join(); // Already complete, never block the tick thread.
                    finish(order, Result.SUCCESS);
                } catch (CompletionException | java.util.concurrent.CancellationException e) {
                    order.permissionSave = null;
                    order.nextAttempt = now + 30000;
                    plugin.getLogger().log(Level.WARNING, "商城权限保存失败，将重试 " + order.file, e);
                }
            } else if (now >= order.nextAttempt && plugin.getServer().getPluginManager().isPluginEnabled("LuckPerms")) {
                Player online = plugin.getServer().getPlayer(order.player);
                if (online != null && online.isOnline()) grantWithLuckPerms(order, online, true);
            }
            return;
        }
        Player player = plugin.getServer().getPlayer(order.player);
        if (player == null || !player.isOnline()) return;
        if (player.hasPermission(order.permission)) {
            finish(order, Result.SUCCESS);
        } else if (order.state == State.PAID) {
            dispatch(order, player);
        } else if (order.replay && order.isPermissionSetCommand(player)) {
            // After a restart a persisted dispatch may never have reached LuckPerms.
            // Reapplying this exact permission assignment to the same user is idempotent.
            order.replay = false;
            plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), order.command);
        } else if (now >= order.nextAttempt) {
            uncertain(order);
        }
    }

    private Result finish(Order order, Result result) {
        try {
            Files.deleteIfExists(order.file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "清理商城订单失败 " + order.file, e);
            // A successful refund is still marked REFUNDING on disk; never repeat it.
        }
        pending.remove(order.file);
        Consumer<Result> callback = order.callback;
        order.callback = null;
        if (callback != null) callback.accept(result);
        return result;
    }

    private void uncertain(Order order) {
        if (order.warned) return;
        order.warned = true;
        plugin.getLogger().warning("请核对待处理的商城订单 " + order.file + "，当前状态 " + order.state);
    }

    private Path fileFor(UUID player, String permission) {
        String key = permission.toLowerCase(Locale.ROOT);
        return directory.resolve(player + "_" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)) + ".yml");
    }

    private void load(Path file) {
        try {
            YamlConfiguration data = new YamlConfiguration();
            data.load(file.toFile());
            Order order = new Order(file, UUID.fromString(data.getString("player")), data.getString("permission"),
                    data.getString("currency"), data.getDouble("amount"), data.getString("command"));
            if (!file.equals(fileFor(order.player, order.permission)) || order.currency == null || order.command == null
                    || !Double.isFinite(order.amount) || order.amount <= 0) throw new IOException("订单内容无效");
            order.state = State.valueOf(data.getString("state"));
            order.replay = true;
            order.nextAttempt = 0;
            pending.put(file, order);
            if (order.state == State.CHARGING || order.state == State.REFUNDING) uncertain(order);
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "无法读取商城订单 " + file, e);
        }
    }

    private boolean save(Order order, State state) {
        YamlConfiguration data = new YamlConfiguration();
        data.set("player", order.player.toString());
        data.set("permission", order.permission);
        data.set("currency", order.currency);
        data.set("amount", order.amount);
        data.set("command", order.command);
        data.set("state", state.name());
        try {
            Files.createDirectories(directory);
            Path tmp = Files.createTempFile(directory, "order-", ".tmp");
            try {
                Files.write(tmp, data.saveToString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE, StandardOpenOption.SYNC);
                try {
                    Files.move(tmp, order.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, order.file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
            order.state = state;
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "保存商城订单失败 " + order.file, e);
            return false;
        }
    }

    private static final class Order {
        final Path file;
        final UUID player;
        final String permission;
        final String currency;
        final double amount;
        final String command;
        State state;
        boolean replay;
        boolean warned;
        CompletableFuture<Void> permissionSave;
        long nextAttempt = System.currentTimeMillis() + 30000;
        Consumer<Result> callback;

        Order(Path file, UUID player, String permission, String currency, double amount, String command) {
            this.file = file;
            this.player = player;
            this.permission = permission;
            this.currency = currency;
            this.amount = amount;
            this.command = command;
        }

        boolean isPermissionSetCommand(Player online) {
            return command.equalsIgnoreCase("lp user " + online.getName() + " permission set " + permission + " true");
        }
    }
}
