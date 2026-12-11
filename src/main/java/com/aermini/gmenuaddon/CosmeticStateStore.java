package com.aermini.gmenuaddon;

import com.zaxxer.hikari.HikariDataSource;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

final class CosmeticStateStore implements AutoCloseable {
    static final class Selection {
        final String group;
        final String id;

        Selection(String group, String id) {
            this.group = group;
            this.id = id;
        }
    }

    private static final long RETRY_MILLIS = 5000;
    private final Path folder;
    private final Logger log;
    private final ScheduledThreadPoolExecutor worker;
    private final String writer = UUID.randomUUID().toString();
    private long clock;
    private Target active;
    private volatile boolean closed;

    CosmeticStateStore(JavaPlugin plugin, YamlConfiguration database) {
        folder = plugin.getDataFolder().toPath();
        log = plugin.getLogger();
        active = new Target(new CosmeticDatabase(folder, database));
        worker = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "GadgetsMenuAddon-GLOBAL-storage");
            thread.setDaemon(true);
            thread.setContextClassLoader(CosmeticStateStore.class.getClassLoader());
            return thread;
        });
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        worker.scheduleWithFixedDelay(() -> {
            try {
                active.recover();
                active.flush();
            } catch (Exception e) {
                active.report(e);
            }
        }, 0, RETRY_MILLIS, TimeUnit.MILLISECONDS);
    }

    CompletableFuture<Selection> load(UUID player) {
        return submit(() -> {
            active.recover();
            if (active.pending.containsKey(player)) active.flush();
            Change pending = active.pending.get(player);
            if (pending != null) return pending.value;
            try (Connection db = active.connection();
                 PreparedStatement read = db.prepareStatement("SELECT revision,group_key,cosmetic_id FROM "
                         + CosmeticDatabase.TABLE + " WHERE player_uuid=?")) {
                read.setString(1, player.toString());
                try (ResultSet rs = read.executeQuery()) {
                    if (!rs.next()) return null;
                    observe(rs.getString(1));
                    return rs.getString(2) == null ? null : new Selection(rs.getString(2), rs.getString(3));
                }
            }
        });
    }

    CompletableFuture<Void> save(UUID player, String group, String id) {
        final long requestedAt = System.currentTimeMillis() * 1000L;
        return submit(() -> {
            if ((group == null) != (id == null) || (group != null &&
                    (group.isEmpty() || id.isEmpty() || group.length() > 255 || id.length() > 255))) {
                throw new IllegalArgumentException("Invalid GLOBAL group or item ID");
            }
            active.recover();
            // A tombstone keeps an older equip retry from resurrecting a cleared selection.
            clock = Math.max(clock + 1, requestedAt);
            Change change = new Change(player, String.format(Locale.ROOT, "%019d-%s", clock, writer),
                    group == null ? null : new Selection(group, id));
            active.record(change);
            return active.queueFlush();
        }).thenCompose(completion -> completion);
    }

    CompletableFuture<Boolean> reconfigure(YamlConfiguration config) {
        return submit(() -> {
            CosmeticDatabase candidate = new CosmeticDatabase(folder, config);
            if (active.settings.sameConfig(candidate)) return false;
            Target next = new Target(candidate);
            // Resolve any remaining writes on their original target. On failure its journal stays put.
            active.recover();
            active.flush();
            try {
                next.recover();
                try (Connection ignored = next.connection()) { /* validate schema and credentials */ }
            } catch (Exception e) {
                next.closePool();
                throw e;
            }
            active.closePool();
            active = next;
            active.flush();
            return true;
        });
    }

    private void observe(String revision) {
        clock = Math.max(clock, Long.parseLong(revision.substring(0, 19)));
    }

    private synchronized <T> CompletableFuture<T> submit(Callable<T> task) {
        CompletableFuture<T> result = new CompletableFuture<>();
        if (closed) {
            result.completeExceptionally(new RejectedExecutionException("GLOBAL store closed"));
            return result;
        }
        worker.execute(() -> {
            try {
                result.complete(task.call());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            worker.execute(() -> active.closePool());
            worker.shutdown();
        }
        // All accepted writes before the close marker reach the database or their local journal.
        boolean interrupted = false;
        while (!worker.isTerminated()) {
            try {
                if (!worker.awaitTermination(10, TimeUnit.SECONDS)) log.warning("正在排空 GLOBAL 待写记录。");
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static final class Change {
        final UUID player;
        final String revision;
        final Selection value;

        Change(UUID player, String revision, Selection value) {
            this.player = player;
            this.revision = revision;
            this.value = value;
        }
    }

    private final class Target {
        final CosmeticDatabase settings;
        final Path journal;
        final Map<UUID, Change> pending = new LinkedHashMap<>();
        boolean recovered;
        long retryAfter;
        long lastWarning;
        HikariDataSource pool;
        CompletableFuture<Void> queuedFlush;

        Target(CosmeticDatabase settings) {
            this.settings = settings;
            UUID key = UUID.nameUUIDFromBytes(settings.identity.getBytes(StandardCharsets.UTF_8));
            journal = folder.resolve("global-pending").resolve(key.toString());
        }

        void recover() throws IOException {
            if (recovered) return;
            Files.createDirectories(journal);
            try (DirectoryStream<Path> files = Files.newDirectoryStream(journal, "*.state")) {
                for (Path file : files) {
                    String basename = file.getFileName().toString();
                    UUID player = UUID.fromString(basename.substring(0, basename.length() - 6));
                    try (DataInputStream data = new DataInputStream(Files.newInputStream(file))) {
                        String rev = data.readUTF();
                        observe(rev);
                        Selection value = data.readBoolean() ? new Selection(data.readUTF(), data.readUTF()) : null;
                        pending.put(player, new Change(player, rev, value));
                    }
                }
            }
            recovered = true;
        }

        void record(Change change) throws IOException {
            Path tmp = Files.createTempFile(journal, "change-", ".tmp");
            try {
                try (FileOutputStream stream = new FileOutputStream(tmp.toFile());
                     DataOutputStream data = new DataOutputStream(stream)) {
                    data.writeUTF(change.revision);
                    data.writeBoolean(change.value != null);
                    if (change.value != null) {
                        data.writeUTF(change.value.group);
                        data.writeUTF(change.value.id);
                    }
                    data.flush();
                    stream.getFD().sync();
                }
                Path dest = journal.resolve(change.player + ".state");
                try {
                    Files.move(tmp, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
                }
                pending.put(change.player, change);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }

        Connection connection() throws SQLException, IOException {
            if (closed) throw new SQLException("GLOBAL 数据库正在关闭");
            if (System.currentTimeMillis() < retryAfter) throw new SQLException("GLOBAL 数据库等待重试");
            try {
                if (pool == null) pool = settings.open();
                return pool.getConnection();
            } catch (SQLException | RuntimeException | IOException e) {
                retryAfter = System.currentTimeMillis() + RETRY_MILLIS;
                throw e;
            }
        }

        CompletableFuture<Void> queueFlush() {
            // Append one SQL pass behind the already-queued journal writes; rapid toggles coalesce.
            synchronized (CosmeticStateStore.this) {
                if (closed) return CompletableFuture.completedFuture(null);
                if (queuedFlush != null) return queuedFlush;
                CompletableFuture<Void> completion = new CompletableFuture<>();
                queuedFlush = completion;
                worker.execute(() -> {
                    queuedFlush = null;
                    if (this == active) flush();
                    completion.complete(null);
                });
                return completion;
            }
        }

        void flush() {
            if (closed || pending.isEmpty() || System.currentTimeMillis() < retryAfter) return;
            try (Connection db = connection()) {
                for (Change change : new ArrayList<>(pending.values())) {
                    if (closed) break;
                    apply(db, change);
                    Files.deleteIfExists(journal.resolve(change.player + ".state"));
                    pending.remove(change.player);
                }
            } catch (Exception e) {
                retryAfter = System.currentTimeMillis() + RETRY_MILLIS;
                report(e);
            }
        }

        void report(Exception e) {
            if (System.currentTimeMillis() - lastWarning < 30000) return;
            lastWarning = System.currentTimeMillis();
            log.log(Level.WARNING, "GLOBAL 待写状态将保留并重试", e);
        }

        void apply(Connection db, Change change) throws SQLException {
            String table = CosmeticDatabase.TABLE;
            // Also supported by the older SQLite included with Spigot 1.8.
            String insert = settings.sqlite == null ? "INSERT IGNORE INTO " : "INSERT OR IGNORE INTO ";
            db.setAutoCommit(false);
            try (PreparedStatement seed = db.prepareStatement(insert + table + " (player_uuid,revision) VALUES (?,?)");
                 PreparedStatement update = db.prepareStatement("UPDATE " + table
                         + " SET group_key=?,cosmetic_id=?,revision=? WHERE player_uuid=? AND revision<?")) {
                seed.setString(1, change.player.toString());
                seed.setString(2, "");
                seed.executeUpdate();
                update.setString(1, change.value == null ? null : change.value.group);
                update.setString(2, change.value == null ? null : change.value.id);
                update.setString(3, change.revision);
                update.setString(4, change.player.toString());
                update.setString(5, change.revision);
                update.executeUpdate();
                db.commit();
            } catch (SQLException e) {
                db.rollback();
                throw e;
            } finally {
                db.setAutoCommit(true);
            }
        }

        void closePool() {
            if (pool != null) pool.close();
            pool = null;
        }
    }
}
