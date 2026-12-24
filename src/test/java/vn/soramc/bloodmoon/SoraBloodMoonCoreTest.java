package vn.soramc.bloodmoon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.soramc.bloodmoon.farm.FarmZone;
import org.bukkit.NamespacedKey;
import vn.soramc.bloodmoon.mob.BloodMobFactory;
import vn.soramc.bloodmoon.mob.BloodMobType;
import vn.soramc.bloodmoon.mob.TotemBypassManager;
import vn.soramc.bloodmoon.storage.PlayerStats;
import vn.soramc.bloodmoon.storage.StorageManager;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class SoraBloodMoonCoreTest {

    @Test
    void playerStatsTenKillMilestoneAndUtc7Rollover() {
        UUID uuid = UUID.randomUUID();
        PlayerStats stats = new PlayerStats(uuid, "mikundz", 0, 0, 0, 0.0, 0.0, "2026-12-22");

        for (int i = 1; i <= 9; i++) {
            assertEquals(0, stats.recordKill("mikundz", i == 5, 10));
        }
        assertEquals(9, stats.getMilestoneProgress());
        assertEquals(1, stats.getMutantsKilled());

        assertEquals(1, stats.recordKill("mikundz", false, 10));
        assertEquals(0, stats.getMilestoneProgress());
        assertEquals(10, stats.getTotalKills());

        stats.recordMoneyEarned(2000.0, "2026-12-22");
        assertEquals(2000.0, stats.getDailyMoneyEarned("2026-12-22"), 0.01);
        assertEquals(0.0, stats.getDailyMoneyEarned("2026-12-23"), 0.01);
        assertEquals(2000.0, stats.getTotalMoneyEarned(), 0.01);
    }

    @Test
    void farmZoneBoundsExpiryAndClaimIsolation() {
        long now = System.currentTimeMillis();
        FarmZone wildAuto = new FarmZone("auto-wild", "world", 100, 140, -200, 14, 22, FarmZone.ZoneType.AUTO_FARM, now + 5000L, null);
        assertTrue(wildAuto.contains("world", 114, 162, -186));
        assertFalse(wildAuto.contains("world", 115, 140, -200));
        assertFalse(wildAuto.contains("world_nether", 100, 140, -200));
        assertFalse(wildAuto.isExpired(now + 1000L));
        assertTrue(wildAuto.isExpired(now + 6000L));

        // Claim isolation: wilderness AUTO_FARM must NEVER spill into a GriefPrevention claim!
        assertTrue(wildAuto.matchesClaimScope(null));
        assertFalse(wildAuto.matchesClaimScope("PlayerB"));

        // Claim A's farm breaches ONLY inside Claim A (never spills into Claim B or wilderness!)
        FarmZone claimAFarm = new FarmZone("auto-claimA", "world", 200, 120, 200, 14, 22, FarmZone.ZoneType.AUTO_FARM, now + 5000L, "PlayerA");
        assertTrue(claimAFarm.matchesClaimScope("PlayerA"));
        assertFalse(claimAFarm.matchesClaimScope("PlayerB"));
        assertFalse(claimAFarm.matchesClaimScope(null));

        wildAuto.refreshExpiry(now + 20000L);
        assertFalse(wildAuto.isExpired(now + 6000L));

        FarmZone manualSafe = new FarmZone("safe-1", "world", 0, 64, 0, 20, 20, FarmZone.ZoneType.PROTECTED_SAFE, Long.MAX_VALUE, null);
        assertFalse(manualSafe.isExpired(Long.MAX_VALUE));
    }

    @Test
    void sqliteWalStorageReadOnlyLookupAndDirtyBatchFlush(@TempDir Path tempDir) throws Exception {
        File dbFile = tempDir.resolve("test-bloodmoon.db").toFile();
        Logger logger = Logger.getLogger("SoraBloodMoonTest");

        UUID pid = UUID.randomUUID();
        UUID bystanderId = UUID.randomUUID();

        StorageManager storage = new StorageManager(dbFile, logger);
        storage.initialize();

        // Read-only lookup must NOT create 0-kill entries
        assertNull(storage.getStatsIfPresent(bystanderId));

        PlayerStats st = storage.getOrCreateStats(pid, "mikundz");
        for (int i = 0; i < 10; i++) {
            st.recordKill("mikundz", i % 5 == 0, 10);
        }
        st.recordMoneyEarned(2000.0, TimeUtil.todayDateKey());
        storage.saveStatsAsync(st);

        assertEquals(1, storage.incrementDailyBloodMoonRuns("2026-12-25"));
        assertEquals(2, storage.incrementDailyBloodMoonRuns("2026-12-25"));

        FarmZone manualZone = new FarmZone("farm-world-10-120-10", "world", 10, 120, 10, 14, 22, FarmZone.ZoneType.MANUAL_FARM, Long.MAX_VALUE, null);
        storage.saveManualZoneAsync(manualZone);
        storage.shutdown();

        StorageManager reloaded = new StorageManager(dbFile, logger);
        reloaded.initialize();
        assertEquals(2, reloaded.getDailyBloodMoonRuns("2026-12-25"));
        assertNull(reloaded.getStatsIfPresent(bystanderId));
        PlayerStats loadedStats = reloaded.getStatsIfPresent(pid);
        assertNotNull(loadedStats);
        assertEquals(10, loadedStats.getTotalKills());
        assertEquals(2, loadedStats.getMutantsKilled());
        assertEquals(2000.0, loadedStats.getTotalMoneyEarned(), 0.01);

        List<FarmZone> zones = reloaded.loadManualZones();
        assertEquals(1, zones.size());
        assertEquals("farm-world-10-120-10", zones.get(0).getId());
        assertEquals(FarmZone.ZoneType.MANUAL_FARM, zones.get(0).getType());

        reloaded.deleteManualZoneAsync(manualZone.getId());
        reloaded.shutdown();

        StorageManager afterDelete = new StorageManager(dbFile, logger);
        afterDelete.initialize();
        assertTrue(afterDelete.loadManualZones().isEmpty());
        afterDelete.shutdown();
    }

    @Test
    void totemBypassManagerNoGraceWindowLeak() {
        TotemBypassManager mgr = new TotemBypassManager();
        UUID pid = UUID.randomUUID();
        assertFalse(mgr.shouldBypassTotem(pid));
        mgr.recordTotemPopIfTracked(pid);
        assertFalse(mgr.shouldBypassTotem(pid));
    }

    @Test
    void mobTypesAndTimeUtil() {
        assertEquals(BloodMobType.TNT_BOMBER, BloodMobType.fromString("tnt_bomber"));
        assertEquals(BloodMobType.MACE_ELYTRA, BloodMobType.fromString("mace_elytra"));
        assertEquals(BloodMobType.SPEAR_DASHER, BloodMobType.fromString("spear_dasher"));
        assertEquals(BloodMobType.WEB_CART_BOMBER, BloodMobType.fromString("web_cart_bomber"));
        assertEquals(BloodMobType.TITAN_ENDERMAN, BloodMobType.fromString("titan_enderman"));
        assertEquals(BloodMobType.LIGHTNING_DROWNED, BloodMobType.fromString("lightning_drowned"));
        assertEquals(BloodMobType.NETHERPOT_ZOMBIE, BloodMobType.fromString("netherpot_zombie"));
        assertTrue(BloodMobType.LIGHTNING_DROWNED.isSpecialOrBoss());
        assertTrue(BloodMobType.NETHERPOT_ZOMBIE.isSpecialOrBoss());
        assertTrue(BloodMobType.SPEAR_DASHER.isSpecialOrBoss());
        assertFalse(BloodMobType.ENHANCED.isSpecialOrBoss());
        assertEquals(BloodMobType.BLOOD_WITCH, BloodMobType.fromString("blood_witch"));
        assertEquals(BloodMobType.TITAN_ZOMBIE, BloodMobType.fromString("titan_zombie"));
        assertTrue(BloodMobType.MUTANT_ZOMBIE.isMutant());
        assertTrue(BloodMobType.TITAN_ZOMBIE.isTitan());
        assertTrue(BloodMobType.TITAN_ZOMBIE.isBossTier());
        assertFalse(BloodMobType.BREACHER.isMutant());
        assertEquals("05:09", TimeUtil.formatDurationSeconds(309));
        assertTrue(TimeUtil.todayDateKey().matches("\\d{4}-\\d{2}-\\d{2}"));
    }

    @Test
    void pdcNamespaceFilterAllowsBenignPluginsAndBlocksCustomMobPlugins() {
        Set<String> ignored = Set.of("elitemobs", "mythicmobs", "citizens", "sorapet");
        // Utility/anti-lag/season plugins must NOT block Blood Moon mob enhancement
        assertFalse(BloodMobFactory.hasBlockedPdcNamespace(
                List.of(NamespacedKey.fromString("guardianshieldmachine:spawn_ts"),
                        NamespacedKey.fromString("aeternumseasons:season_tag")),
                ignored));
        // Custom boss/NPC plugins MUST stay protected
        assertTrue(BloodMobFactory.hasBlockedPdcNamespace(
                List.of(NamespacedKey.fromString("guardianshieldmachine:spawn_ts"),
                        NamespacedKey.fromString("elitemobs:elite_level")),
                ignored));
        assertFalse(BloodMobFactory.hasBlockedPdcNamespace(List.of(), ignored));
    }

    @Test
    void resourceYamlsAreValidSyntax() throws Exception {
        org.yaml.snakeyaml.Yaml yaml = new org.yaml.snakeyaml.Yaml();
        for (String name : List.of("plugin.yml", "config.yml", "messages.yml")) {
            Path p = Path.of("src/main/resources", name);
            try (var reader = Files.newBufferedReader(p)) {
                Object parsed = yaml.load(reader);
                assertNotNull(parsed, name + " must parse to a non-null YAML map");
                assertInstanceOf(Map.class, parsed, name + " root must be a YAML map");
            }
        }
    }
}
