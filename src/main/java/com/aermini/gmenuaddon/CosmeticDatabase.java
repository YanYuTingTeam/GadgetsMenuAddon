package com.aermini.gmenuaddon;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Locale;
import org.bukkit.configuration.file.YamlConfiguration;

final class CosmeticDatabase {
    static final String TABLE = "gma_global_selection";
    static final String GROUP_TABLE = "gma_global_group_selection";
    final Path sqlite;
    final String url;
    final String identity;
    final String user;
    final String password;
    final int size;
    final int timeout;

    CosmeticDatabase(Path folder, YamlConfiguration config) {
        String type = config.getString("type", "sqlite").toLowerCase(Locale.ROOT);
        timeout = config.getInt("pool.connection-timeout-ms", 3000);
        if (timeout < 250 || timeout > 60000) throw new IllegalArgumentException("pool.connection-timeout-ms 须在 250 到 60000 之间");
        if ("sqlite".equals(type)) {
            String filename = config.getString("sqlite.file", "global-cosmetics.db").trim();
            if (filename.isEmpty()) throw new IllegalArgumentException("sqlite.file 为空");
            sqlite = folder.resolve(filename).toAbsolutePath().normalize();
            url = "jdbc:sqlite:" + sqlite;
            identity = url;
            user = password = null;
            size = 1;
        } else {
            if (!"mysql".equals(type) && !"mariadb".equals(type)) throw new IllegalArgumentException("未知的数据库类型 " + type);
            sqlite = null;
            String host = config.getString("mysql.host", "127.0.0.1").trim();
            int port = config.getInt("mysql.port", 3306);
            String database = config.getString("mysql.database", "minecraft").trim();
            String ssl = config.getString("mysql.ssl-mode", "disabled").trim().toLowerCase(Locale.ROOT);
            if (!host.matches("[A-Za-z0-9._:\\[\\]-]+") || port < 1 || port > 65535
                    || !database.matches("[A-Za-z0-9_$-]+")) throw new IllegalArgumentException("mysql 主机、端口或库名无效");
            if (!Arrays.asList("disabled", "trust", "verify-ca", "verify-full").contains(ssl)) throw new IllegalArgumentException("mysql.ssl-mode 无效");
            if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
            identity = "jdbc:mariadb://" + host.toLowerCase(Locale.ROOT) + ":" + port + "/" + database;
            url = identity + "?sslMode=" + ssl + "&connectTimeout=" + timeout + "&socketTimeout=" + timeout;
            user = config.getString("mysql.username", "minecraft");
            password = config.getString("mysql.password", "");
            size = config.getInt("pool.maximum-size", 4);
            if (size < 1 || size > 64) throw new IllegalArgumentException("pool.maximum-size 须在 1 到 64 之间");
        }
    }

    boolean sameConfig(CosmeticDatabase other) {
        return url.equals(other.url) && java.util.Objects.equals(user, other.user)
                && java.util.Objects.equals(password, other.password) && size == other.size && timeout == other.timeout;
    }

    HikariDataSource open() throws SQLException, IOException {
        HikariConfig config = new HikariConfig();
        config.setPoolName("GadgetsMenuAddon-GLOBAL");
        config.setMaximumPoolSize(size);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(timeout);
        config.setValidationTimeout(Math.min(1000, timeout));
        config.setInitializationFailTimeout(-1);
        config.setConnectionTestQuery("SELECT 1");
        if (sqlite != null) {
            Files.createDirectories(sqlite.getParent());
            // Both supported Spigot versions ship the native SQLite driver.
            config.setDataSourceClassName("org.sqlite.SQLiteDataSource");
            config.setConnectionInitSql("PRAGMA busy_timeout=" + timeout);
        } else {
            config.setDataSourceClassName("org.mariadb.jdbc.MariaDbDataSource");
            config.setUsername(user);
            config.setPassword(password);
        }
        config.addDataSourceProperty("url", url);
        HikariDataSource pool = new HikariDataSource(config);
        try (Connection connection = pool.getConnection(); Statement sql = connection.createStatement()) {
            // The original per-player row represents a full replacement, including legacy equips.
            String engine = sqlite == null ? " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4" : "";
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS " + TABLE + " (player_uuid VARCHAR(36) PRIMARY KEY,"
                    + " revision VARCHAR(64) NOT NULL, group_key VARCHAR(255), cosmetic_id VARCHAR(255))" + engine);
            String groupType = sqlite == null ? "VARCHAR(255) COLLATE utf8mb4_bin" : "VARCHAR(255)";
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS " + GROUP_TABLE + " (player_uuid VARCHAR(36) NOT NULL,"
                    + " group_key " + groupType + " NOT NULL, cosmetic_id VARCHAR(255), revision VARCHAR(64) NOT NULL,"
                    + " PRIMARY KEY (player_uuid,group_key))" + engine);
            // Detect a pre-existing, incompatible table before replacing a live pool.
            sql.executeQuery("SELECT player_uuid,revision,group_key,cosmetic_id FROM " + TABLE + " WHERE 1=0").close();
            sql.executeQuery("SELECT player_uuid,revision,group_key,cosmetic_id FROM " + GROUP_TABLE + " WHERE 1=0").close();
            return pool;
        } catch (SQLException | RuntimeException e) {
            pool.close();
            throw e;
        }
    }
}
