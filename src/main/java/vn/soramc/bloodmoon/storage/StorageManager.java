package vn.soramc.bloodmoon.storage;

import vn.soramc.bloodmoon.farm.FarmZone;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Async SQLite WAL storage manager.
 * - Read-only lookups never pollute statsCache with 0-kill players.
 * - Tracks dirty UUIDs and flushes in a single SQLite transaction on the DB thread before closing connection.
 * - Caches Top-N leaderboard snapshots for 15 seconds to eliminate GUI click sorting overhead.
 */
public final class StorageManager {

    private final File dbFile;
    private final Logger logger;
    private final ExecutorService dbExecutor;
    private final ConcurrentHashMap<UUID, PlayerStats> statsCache = new ConcurrentHashMap<>();
    private final Set<UUID> dirtyStats = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Integer> dailyBloodMoonRuns = new ConcurrentHashMap<>();
    private final Set<String> dirtyDailyRuns = ConcurrentHashMap.newKeySet();

    private volatile List<PlayerStats.Snapshot> cachedTopKillers = List.of();
    private volatile long topCacheExpiresAtMillis = 0L;
    private volatile boolean shuttingDown = false;

    private Connection connection;

    public StorageManager(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger;
        this.dbExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SoraBloodMoon-SQLite");
            t.setDaemon(true);
            return t;
        });
    }

    public void initialize() throws SQLException {
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }

        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {
            // DriverManager service loader handles JDBC on modern JDKs.
        }

        this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA synchronous=NORMAL;");
            st.execute("PRAGMA busy_timeout=5000;");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS player_stats (
                        uuid TEXT PRIMARY KEY,
                        name TEXT NOT NULL,
                        total_kills INTEGER NOT NULL DEFAULT 0,
                        milestone_progress INTEGER NOT NULL DEFAULT 0,
                        mutants_killed INTEGER NOT NULL DEFAULT 0,
                        total_money_earned REAL NOT NULL DEFAULT 0.0,
                        daily_money_earned REAL NOT NULL DEFAULT 0.0,
                        daily_date_utc7 TEXT NOT NULL
                    );
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS manual_zones (
                        id TEXT PRIMARY KEY,
                        world TEXT NOT NULL,
                        x INTEGER NOT NULL,
                        y INTEGER NOT NULL,
                        z INTEGER NOT NULL,
                        radius_xz INTEGER NOT NULL,
                        radius_y INTEGER NOT NULL,
                        zone_type TEXT NOT NULL
                    );
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS daily_bloodmoon_runs (
                        date_utc7 TEXT PRIMARY KEY,
                        run_count INTEGER NOT NULL DEFAULT 0
                    );
                    """);
        }
        loadAllStatsIntoCache();
        loadDailyBloodMoonRuns();
    }

    private void loadAllStatsIntoCache() throws SQLException {
        String sql = "SELECT uuid, name, total_kills, milestone_progress, mutants_killed, total_money_earned, daily_money_earned, daily_date_utc7 FROM player_stats";
        try (PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    PlayerStats stats = new PlayerStats(
                            uuid,
                            rs.getString("name"),
                            rs.getInt("total_kills"),
                            rs.getInt("milestone_progress"),
                            rs.getInt("mutants_killed"),
                            rs.getDouble("total_money_earned"),
                            rs.getDouble("daily_money_earned"),
                            rs.getString("daily_date_utc7")
                    );
                    statsCache.put(uuid, stats);
                } catch (IllegalArgumentException ignored) {
                    // Skip malformed UUID rows
                }
            }
        }
    }

    private void loadDailyBloodMoonRuns() throws SQLException {
        String sql = "SELECT date_utc7, run_count FROM daily_bloodmoon_runs";
        try (PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                dailyBloodMoonRuns.put(rs.getString("date_utc7"), rs.getInt("run_count"));
            }
        }
    }

    public int getDailyBloodMoonRuns(String dateUtc7) {
        if (dateUtc7 == null || dateUtc7.isBlank()) {
            return 0;
        }
        return dailyBloodMoonRuns.getOrDefault(dateUtc7, 0);
    }

    public int incrementDailyBloodMoonRuns(String dateUtc7) {
        if (dateUtc7 == null || dateUtc7.isBlank()) {
            return 0;
        }
        int next = dailyBloodMoonRuns.merge(dateUtc7, 1, Integer::sum);
        dirtyDailyRuns.add(dateUtc7);
        if (!shuttingDown && !dbExecutor.isShutdown()) {
            dbExecutor.execute(() -> upsertDailyRunSync(dateUtc7, next));
        }
        return next;
    }

    private void upsertDailyRunSync(String dateUtc7, int runCount) {
        if (connection == null) {
            return;
        }
        String sql = """
                INSERT INTO daily_bloodmoon_runs (date_utc7, run_count)
                VALUES (?, ?)
                ON CONFLICT(date_utc7) DO UPDATE SET run_count = excluded.run_count;
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, dateUtc7);
            ps.setInt(2, runCount);
            ps.executeUpdate();
            dirtyDailyRuns.remove(dateUtc7);
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed saving daily blood moon run count for " + dateUtc7, e);
        }
    }

    /**
     * Read-only lookup used by PlaceholderAPI, GUI, and join events so 0-kill players never bloat cache/SQLite.
     */
    public PlayerStats getStatsIfPresent(UUID uuid) {
        return uuid == null ? null : statsCache.get(uuid);
    }

    /**
     * Gets or creates stats when actually recording a Blood Moon kill/reward.
     */
    public PlayerStats getOrCreateStats(UUID uuid, String name) {
        PlayerStats existing = statsCache.get(uuid);
        if (existing != null) {
            existing.setName(name);
            return existing;
        }
        PlayerStats created = new PlayerStats(
                uuid,
                name != null ? name : uuid.toString().substring(0, 8),
                0, 0, 0, 0.0, 0.0, TimeUtil.todayDateKey()
        );
        PlayerStats race = statsCache.putIfAbsent(uuid, created);
        return race != null ? race : created;
    }

    public PlayerStats findStatsByName(String playerName) {
        if (playerName == null) {
            return null;
        }
        for (PlayerStats stats : statsCache.values()) {
            if (playerName.equalsIgnoreCase(stats.getName())) {
                return stats;
            }
        }
        return null;
    }

    public List<PlayerStats.Snapshot> getTopKillers(int limit) {
        long now = System.currentTimeMillis();
        if (now > topCacheExpiresAtMillis) {
            String today = TimeUtil.todayDateKey();
            cachedTopKillers = statsCache.values().stream()
                    .map(s -> s.snapshot(today))
                    .filter(s -> s.totalKills() > 0)
                    .sorted(Comparator.comparingInt(PlayerStats.Snapshot::totalKills).reversed())
                    .limit(10)
                    .toList();
            topCacheExpiresAtMillis = now + 15_000L;
        }
        List<PlayerStats.Snapshot> snap = cachedTopKillers;
        int capped = Math.min(Math.max(1, limit), snap.size());
        return snap.subList(0, capped);
    }

    public void saveStatsAsync(PlayerStats stats) {
        dirtyStats.add(stats.getUuid());
        topCacheExpiresAtMillis = 0L; // Refresh top cache lazily on next read
        if (shuttingDown || dbExecutor.isShutdown()) {
            return;
        }
        PlayerStats.Snapshot snap = stats.snapshot(TimeUtil.todayDateKey());
        dbExecutor.execute(() -> {
            if (upsertStatsSync(snap)) {
                dirtyStats.remove(snap.uuid());
            }
        });
    }

    private boolean upsertStatsSync(PlayerStats.Snapshot snap) {
        if (connection == null) {
            return false;
        }
        String sql = """
                INSERT INTO player_stats (uuid, name, total_kills, milestone_progress, mutants_killed, total_money_earned, daily_money_earned, daily_date_utc7)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(uuid) DO UPDATE SET
                    name = excluded.name,
                    total_kills = excluded.total_kills,
                    milestone_progress = excluded.milestone_progress,
                    mutants_killed = excluded.mutants_killed,
                    total_money_earned = excluded.total_money_earned,
                    daily_money_earned = excluded.daily_money_earned,
                    daily_date_utc7 = excluded.daily_date_utc7;
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            bindStats(ps, snap);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed saving BloodMoon stats for " + snap.name(), e);
            return false;
        }
    }

    private void upsertBatchSync(List<PlayerStats.Snapshot> snapshots) {
        if (connection == null || snapshots.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO player_stats (uuid, name, total_kills, milestone_progress, mutants_killed, total_money_earned, daily_money_earned, daily_date_utc7)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(uuid) DO UPDATE SET
                    name = excluded.name,
                    total_kills = excluded.total_kills,
                    milestone_progress = excluded.milestone_progress,
                    mutants_killed = excluded.mutants_killed,
                    total_money_earned = excluded.total_money_earned,
                    daily_money_earned = excluded.daily_money_earned,
                    daily_date_utc7 = excluded.daily_date_utc7;
                """;
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                for (PlayerStats.Snapshot snap : snapshots) {
                    bindStats(ps, snap);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed batch flushing BloodMoon stats", e);
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
            }
        }
    }

    private void bindStats(PreparedStatement ps, PlayerStats.Snapshot snap) throws SQLException {
        ps.setString(1, snap.uuid().toString());
        ps.setString(2, snap.name());
        ps.setInt(3, snap.totalKills());
        ps.setInt(4, snap.milestoneProgress());
        ps.setInt(5, snap.mutantsKilled());
        ps.setDouble(6, snap.totalMoneyEarned());
        ps.setDouble(7, snap.dailyMoneyEarned());
        ps.setString(8, snap.dailyDateUtc7());
    }

    public List<FarmZone> loadManualZones() {
        List<FarmZone> zones = new ArrayList<>();
        if (connection == null) {
            return zones;
        }
        String sql = "SELECT id, world, x, y, z, radius_xz, radius_y, zone_type FROM manual_zones";
        try (PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                FarmZone.ZoneType type = FarmZone.ZoneType.valueOf(rs.getString("zone_type"));
                zones.add(new FarmZone(
                        rs.getString("id"),
                        rs.getString("world"),
                        rs.getInt("x"),
                        rs.getInt("y"),
                        rs.getInt("z"),
                        rs.getInt("radius_xz"),
                        rs.getInt("radius_y"),
                        type,
                        Long.MAX_VALUE,
                        null
                ));
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed loading manual zones", e);
        }
        return zones;
    }

    public void saveManualZoneAsync(FarmZone zone) {
        if (shuttingDown || dbExecutor.isShutdown()) {
            return;
        }
        dbExecutor.execute(() -> {
            if (connection == null) {
                return;
            }
            String sql = """
                    INSERT INTO manual_zones (id, world, x, y, z, radius_xz, radius_y, zone_type)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET
                        world = excluded.world,
                        x = excluded.x,
                        y = excluded.y,
                        z = excluded.z,
                        radius_xz = excluded.radius_xz,
                        radius_y = excluded.radius_y,
                        zone_type = excluded.zone_type;
                    """;
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, zone.getId());
                ps.setString(2, zone.getWorldName());
                ps.setInt(3, zone.getCenterX());
                ps.setInt(4, zone.getCenterY());
                ps.setInt(5, zone.getCenterZ());
                ps.setInt(6, zone.getRadiusXZ());
                ps.setInt(7, zone.getRadiusY());
                ps.setString(8, zone.getType().name());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed saving manual zone " + zone.getId(), e);
            }
        });
    }

    public void deleteManualZoneAsync(String zoneId) {
        if (shuttingDown || dbExecutor.isShutdown()) {
            return;
        }
        dbExecutor.execute(() -> {
            if (connection == null) {
                return;
            }
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM manual_zones WHERE id = ?")) {
                ps.setString(1, zoneId);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed deleting manual zone " + zoneId, e);
            }
        });
    }

    public void shutdown() {
        shuttingDown = true;
        String today = TimeUtil.todayDateKey();
        List<PlayerStats.Snapshot> pending = new ArrayList<>();
        for (UUID uuid : dirtyStats) {
            PlayerStats stats = statsCache.get(uuid);
            if (stats != null) {
                pending.add(stats.snapshot(today));
            }
        }
        dirtyStats.clear();

        List<String> pendingDailyDates = new ArrayList<>(dirtyDailyRuns);
        dirtyDailyRuns.clear();

        if (!dbExecutor.isShutdown()) {
            dbExecutor.execute(() -> {
                upsertBatchSync(pending);
                for (String d : pendingDailyDates) {
                    Integer c = dailyBloodMoonRuns.get(d);
                    if (c != null) {
                        upsertDailyRunSync(d, c);
                    }
                }
                if (connection != null) {
                    try {
                        connection.close();
                    } catch (SQLException ignored) {
                    }
                    connection = null;
                }
            });
            dbExecutor.shutdown();
            try {
                if (!dbExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                    dbExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                dbExecutor.shutdownNow();
            }
        }
    }
}
