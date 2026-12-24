package vn.soramc.bloodmoon.event;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.config.MessageManager;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Controls Blood Moon lifecycle, automatic night scheduling, BossBar UI, ambient atmosphere,
 * safe dark-area extra mob waves, and end-of-night summaries.
 */
public final class BloodMoonManager {

    private static final long NIGHT_START_TICK = 13000L;
    private static final long NIGHT_ROLL_WINDOW_END = 13600L;
    private static final long DAWN_TICK = 23460L;

    private static final EntityType[] WAVE_SPAWN_TYPES = {
            EntityType.ZOMBIE,
            EntityType.ZOMBIE,
            EntityType.HUSK,
            EntityType.DROWNED,
            EntityType.DROWNED,
            EntityType.SKELETON,
            EntityType.STRAY,
            EntityType.BOGGED,
            EntityType.CREEPER,
            EntityType.SPIDER,
            EntityType.CAVE_SPIDER,
            EntityType.ENDERMAN,
            EntityType.WITCH,
            EntityType.PILLAGER,
            EntityType.VINDICATOR,
            EntityType.BREEZE
    };

    public static final class BloodMoonSession {
        private final UUID worldId;
        private final String worldName;
        private final long nightId;
        private final long startedAtMillis;
        private final long forcedEndAtMillis;
        private final BossBar bossBar;
        private final Map<UUID, Integer> nightKills = new ConcurrentHashMap<>();
        private final Map<UUID, String> killerNames = new ConcurrentHashMap<>();
        private int totalKills;
        private int extraSpawnCounterSeconds;

        BloodMoonSession(UUID worldId, String worldName, long nightId, long startedAtMillis, long forcedEndAtMillis, BossBar bossBar) {
            this.worldId = worldId;
            this.worldName = worldName;
            this.nightId = nightId;
            this.startedAtMillis = startedAtMillis;
            this.forcedEndAtMillis = forcedEndAtMillis;
            this.bossBar = bossBar;
        }

        public UUID getWorldId() { return worldId; }
        public String getWorldName() { return worldName; }
        public long getNightId() { return nightId; }
        public long getStartedAtMillis() { return startedAtMillis; }
        public long getForcedEndAtMillis() { return forcedEndAtMillis; }
        public BossBar getBossBar() { return bossBar; }
        public int getTotalKills() { return totalKills; }
        int incrementAndGetWaveCounter() { return ++extraSpawnCounterSeconds; }
        void resetWaveCounter() { extraSpawnCounterSeconds = 0; }

        void recordKill(Player killer) {
            totalKills++;
            if (killer != null) {
                nightKills.merge(killer.getUniqueId(), 1, Integer::sum);
                killerNames.put(killer.getUniqueId(), killer.getName());
            }
        }

        int getKills(UUID uuid) {
            return nightKills.getOrDefault(uuid, 0);
        }

        String getTopKillerName() {
            return nightKills.entrySet().stream()
                    .max(Comparator.comparingInt(Map.Entry::getValue))
                    .map(e -> killerNames.getOrDefault(e.getKey(), "Không có"))
                    .orElse("Không có");
        }

        int getTopKillerCount() {
            return nightKills.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        }
    }

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final MessageManager messages;

    private final Map<UUID, BloodMoonSession> activeSessions = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastRolledDay = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> quietNightsCount = new ConcurrentHashMap<>();
    private volatile long cachedPrimaryRemainingSeconds = 0L;

    private BukkitTask mainTask;

    public BloodMoonManager(SoraBloodMoonPlugin plugin, ConfigManager config, MessageManager messages) {
        this.plugin = plugin;
        this.config = config;
        this.messages = messages;
    }

    public void startScheduler() {
        stopScheduler();
        this.mainTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickOneSecond, 20L, 20L);
    }

    public void stopScheduler() {
        if (mainTask != null) {
            mainTask.cancel();
            mainTask = null;
        }
    }

    public void shutdown() {
        stopScheduler();
        cachedPrimaryRemainingSeconds = 0L;
        for (UUID worldId : new ArrayList<>(activeSessions.keySet())) {
            World world = Bukkit.getWorld(worldId);
            if (world != null) {
                endBloodMoon(world, false);
            } else {
                BloodMoonSession session = activeSessions.remove(worldId);
                if (session != null) {
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        p.hideBossBar(session.getBossBar());
                    }
                }
            }
        }
    }

    public boolean isBloodMoonActive(World world) {
        return world != null && activeSessions.containsKey(world.getUID());
    }

    public boolean isAnyBloodMoonActive() {
        return !activeSessions.isEmpty();
    }

    public BloodMoonSession getSession(World world) {
        return world == null ? null : activeSessions.get(world.getUID());
    }

    public long getRemainingSeconds(World world) {
        BloodMoonSession session = getSession(world);
        if (session == null || world == null) {
            return 0L;
        }
        if (session.getForcedEndAtMillis() > 0L) {
            return Math.max(0L, (session.getForcedEndAtMillis() - System.currentTimeMillis()) / 1000L);
        }
        long ticksLeft = Math.max(0L, DAWN_TICK - world.getTime());
        return ticksLeft / 20L;
    }

    /**
     * Async-safe cached remaining seconds for PlaceholderAPI.
     */
    public long getPrimaryRemainingSeconds() {
        return cachedPrimaryRemainingSeconds;
    }

    public int getPlayerNightKills(UUID uuid) {
        int sum = 0;
        for (BloodMoonSession session : activeSessions.values()) {
            sum += session.getKills(uuid);
        }
        return sum;
    }

    public int getQuietNights(World world) {
        return world == null ? 0 : quietNightsCount.getOrDefault(world.getUID(), 0);
    }

    public void recordBloodMoonKill(World world, Player killer) {
        BloodMoonSession session = getSession(world);
        if (session != null) {
            session.recordKill(killer);
        }
    }

    public int getTodayBloodMoonRunCount() {
        return plugin.getStorageManager().getDailyBloodMoonRuns(TimeUtil.todayDateKey());
    }

    public boolean hasReachedDailyRealTimeLimit() {
        int maxPerDay = config.getMaxBloodMoonsPerRealDay();
        return maxPerDay > 0 && getTodayBloodMoonRunCount() >= maxPerDay;
    }

    public boolean startBloodMoon(World world, int manualDurationSeconds, boolean triggeredByAdmin) {
        return startBloodMoon(world, manualDurationSeconds, triggeredByAdmin, false);
    }

    public boolean startBloodMoon(World world, int manualDurationSeconds, boolean triggeredByAdmin, boolean forceBypassDailyLimit) {
        if (world == null || !config.isWorldAllowed(world.getName())) {
            return false;
        }
        if (activeSessions.containsKey(world.getUID())) {
            return false;
        }
        if (!forceBypassDailyLimit && hasReachedDailyRealTimeLimit()) {
            return false;
        }
        plugin.getStorageManager().incrementDailyBloodMoonRuns(TimeUtil.todayDateKey());

        if (triggeredByAdmin && config.isForceNightOnAdminStart()) {
            long time = world.getTime();
            if (time < NIGHT_START_TICK || time >= DAWN_TICK) {
                world.setTime(13500L);
            }
        }

        long now = System.currentTimeMillis();
        long forcedEnd = manualDurationSeconds > 0 ? now + manualDurationSeconds * 1000L : 0L;
        long nightId = world.getFullTime() / 24000L;
        long initRem = manualDurationSeconds > 0
                ? manualDurationSeconds
                : Math.max(0L, (DAWN_TICK - world.getTime()) / 20L);

        BossBar bar = BossBar.bossBar(
                messages.get("bloodmoon.bossbar-title", Map.of("time", TimeUtil.formatDurationSeconds(initRem))),
                1.0f,
                BossBar.Color.RED,
                BossBar.Overlay.NOTCHED_10
        );

        BloodMoonSession session = new BloodMoonSession(world.getUID(), world.getName(), nightId, now, forcedEnd, bar);
        activeSessions.put(world.getUID(), session);
        quietNightsCount.put(world.getUID(), 0);
        lastRolledDay.put(world.getUID(), nightId);
        cachedPrimaryRemainingSeconds = initRem;

        messages.broadcastLines("bloodmoon.start-broadcast", Map.of(
                "world", world.getName(),
                "required", String.valueOf(config.getKillsRequiredForReward()),
                "reward", String.format(Locale.US, "%,.0f", config.getKillMilestoneMoney()),
                "normal_reward", String.format(Locale.US, "%,.0f", config.getNormalKillMoney()),
                "mutant_reward", String.format(Locale.US, "%,.0f", config.getMutantKillMoney())
        ));
        for (Player player : world.getPlayers()) {
            player.showBossBar(bar);
            messages.sendTitle(player, "bloodmoon.start-title", "bloodmoon.start-subtitle", Map.of("world", world.getName()));
            player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.85f, 0.65f);
        }

        // Enhance eligible already-existing Monsters ONLY (skips EliteMobs, Bosses, nametagged Iron Farm/Trading Hall zombies!)
        int enhancedCount = 0;
        for (Monster monster : world.getEntitiesByClass(Monster.class)) {
            if (plugin.getBloodMobFactory().isEligibleForEnhancement(monster)) {
                plugin.getBloodMobFactory().enhanceExistingMob(monster, nightId);
                enhancedCount++;
            }
        }
        // Schedule a prompt opening wave (2 seconds after Blood Moon starts)
        if (config.isExtraSpawnEnabled()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                BloodMoonSession active = activeSessions.get(world.getUID());
                if (active == session) {
                    spawnExtraBloodMoonWave(world, session);
                }
            }, 40L);
        }
        if (config.isDebugLogging()) {
            plugin.getLogger().info("[Debug] BloodMoon started in " + world.getName() + "; enhanced " + enhancedCount + " existing mobs.");
        }

        return true;
    }

    public boolean endBloodMoon(World world, boolean announce) {
        if (world == null) {
            return false;
        }
        BloodMoonSession session = activeSessions.remove(world.getUID());
        if (session == null) {
            return false;
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            player.hideBossBar(session.getBossBar());
        }

        if (plugin.getApocalypseAIController() != null) {
            plugin.getApocalypseAIController().clearWorldState(world);
        }

        if (config.isDespawnSpecialMobsOnEnd()) {
            boolean pluginDisabling = !announce && !plugin.isEnabled();
            for (LivingEntity living : world.getEntitiesByClass(LivingEntity.class)) {
                if (plugin.getBloodMobFactory().isBloodMoonMob(living)) {
                    if (pluginDisabling) {
                        living.remove();
                    } else {
                        killRemainingBloodMoonMob(living);
                    }
                }
            }
        }

        if (activeSessions.isEmpty()) {
            cachedPrimaryRemainingSeconds = 0L;
        }

        if (announce) {
            messages.broadcastLines("bloodmoon.end-broadcast", Map.of(
                    "world", world.getName(),
                    "total_kills", String.valueOf(session.getTotalKills()),
                    "top_killer", session.getTopKillerName(),
                    "top_kills", String.valueOf(session.getTopKillerCount())
            ));
            for (Player player : world.getPlayers()) {
                messages.sendTitle(player, "bloodmoon.end-title", "bloodmoon.end-subtitle", Map.of("world", world.getName()));
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f);
            }
        }

        return true;
    }

    /**
     * Cleanly stops a Blood Moon mob from chasing/attacking players and kills it on the spot
     * without popping Mob Totems, dropping loot/EXP, or paying out kill rewards.
     */
    public void killRemainingBloodMoonMob(LivingEntity living) {
        if (living == null || !living.isValid() || living.isDead()) {
            return;
        }
        var factory = plugin.getBloodMobFactory();
        factory.clearTotems(living);
        factory.markEndPurged(living);

        if (living instanceof Mob mob) {
            mob.setTarget(null);
            mob.setAware(false);
        }
        living.setAI(false);
        living.setGliding(false);

        World world = living.getWorld();
        if (world != null) {
            world.spawnParticle(Particle.LARGE_SMOKE, living.getLocation().add(0, 1.0, 0), 8, 0.35, 0.5, 0.35, 0.02);
        }
        living.setHealth(0.0);
        if (!living.isDead() && living.isValid()) {
            living.remove();
        }
    }

    public void syncPlayerBossBar(Player player) {
        for (BloodMoonSession session : activeSessions.values()) {
            if (player.getWorld().getUID().equals(session.getWorldId())) {
                player.showBossBar(session.getBossBar());
            } else {
                player.hideBossBar(session.getBossBar());
            }
        }
    }

    public void hideAllBossBars(Player player) {
        for (BloodMoonSession session : activeSessions.values()) {
            player.hideBossBar(session.getBossBar());
        }
    }

    private void tickOneSecond() {
        long now = System.currentTimeMillis();
        plugin.getMobFarmDetector().cleanupExpired();

        long firstRemaining = 0L;
        boolean foundRemaining = false;

        for (BloodMoonSession session : new ArrayList<>(activeSessions.values())) {
            World world = Bukkit.getWorld(session.getWorldId());
            if (world == null) {
                activeSessions.remove(session.getWorldId());
                continue;
            }

            boolean shouldEnd;
            float progress;
            long remainingSec;

            if (session.getForcedEndAtMillis() > 0L) {
                long totalDuration = Math.max(1000L, session.getForcedEndAtMillis() - session.getStartedAtMillis());
                long remMillis = session.getForcedEndAtMillis() - now;
                shouldEnd = remMillis <= 0L;
                remainingSec = Math.max(0L, remMillis / 1000L);
                progress = Math.max(0.0f, Math.min(1.0f, (float) remMillis / (float) totalDuration));
            } else {
                long time = world.getTime();
                shouldEnd = time < 12500L || time >= DAWN_TICK;
                long remTicks = Math.max(0L, DAWN_TICK - time);
                remainingSec = remTicks / 20L;
                progress = Math.max(0.0f, Math.min(1.0f, (float) remTicks / (float) (DAWN_TICK - NIGHT_START_TICK)));
            }

            if (shouldEnd) {
                endBloodMoon(world, true);
                continue;
            }

            if (!foundRemaining) {
                firstRemaining = remainingSec;
                foundRemaining = true;
            }

            BossBar bar = session.getBossBar();
            bar.name(messages.get("bloodmoon.bossbar-title", Map.of("time", TimeUtil.formatDurationSeconds(remainingSec))));
            bar.progress(progress);

            if (config.isAmbientParticles()) {
                spawnAmbientCrimsonParticles(world);
            }
        }

        cachedPrimaryRemainingSeconds = firstRemaining;

        if (config.isAutoTrigger()) {
            for (World world : Bukkit.getWorlds()) {
                if (!config.isWorldAllowed(world.getName()) || activeSessions.containsKey(world.getUID())) {
                    continue;
                }
                long time = world.getTime();
                if (time >= NIGHT_START_TICK && time <= NIGHT_ROLL_WINDOW_END) {
                    long dayIndex = world.getFullTime() / 24000L;
                    long prevRolled = lastRolledDay.getOrDefault(world.getUID(), -1L);
                    if (dayIndex != prevRolled) {
                        lastRolledDay.put(world.getUID(), dayIndex);
                        tryRollAutoBloodMoon(world);
                    }
                }
            }
        }

        if (config.isExtraSpawnEnabled() && !activeSessions.isEmpty()) {
            int interval = config.getExtraSpawnIntervalSeconds();
            for (BloodMoonSession session : activeSessions.values()) {
                if (session.incrementAndGetWaveCounter() >= interval) {
                    session.resetWaveCounter();
                    World world = Bukkit.getWorld(session.getWorldId());
                    if (world != null) {
                        spawnExtraBloodMoonWave(world, session);
                    }
                }
            }
        }
    }

    private void tryRollAutoBloodMoon(World world) {
        if (hasReachedDailyRealTimeLimit()) {
            return;
        }
        if (world.getPlayers().size() < config.getMinOnlinePlayers()) {
            return;
        }
        int quiet = quietNightsCount.getOrDefault(world.getUID(), 0) + 1;
        int minBetween = config.getMinNightsBetween();
        int guaranteed = config.getGuaranteedEveryNNights();

        boolean trigger = false;
        if (guaranteed > 0 && quiet >= guaranteed) {
            trigger = true;
        } else if (quiet > minBetween) {
            trigger = ThreadLocalRandom.current().nextDouble() < config.getNightlyChance();
        }

        if (trigger) {
            startBloodMoon(world, 0, false);
        } else {
            quietNightsCount.put(world.getUID(), quiet);
        }
    }

    private void spawnAmbientCrimsonParticles(World world) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Particle.DustOptions bloodDust = new Particle.DustOptions(Color.fromRGB(190, 15, 25), 1.3f);
        for (Player player : world.getPlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR) continue;
            Location base = player.getLocation();
            for (int i = 0; i < 4; i++) {
                double ox = rnd.nextDouble(-9.0, 9.0);
                double oy = rnd.nextDouble(0.5, 5.5);
                double oz = rnd.nextDouble(-9.0, 9.0);
                player.spawnParticle(Particle.DUST, base.getX() + ox, base.getY() + oy, base.getZ() + oz, 1, 0, 0, 0, 0, bloodDust);
            }
        }
    }

    private void spawnExtraBloodMoonWave(World world, BloodMoonSession session) {
        List<Player> candidates = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            if (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE) {
                candidates.add(p);
            }
        }
        if (candidates.isEmpty()) {
            if (config.isDebugLogging()) {
                plugin.getLogger().info("[Debug] Extra wave skipped in " + world.getName() + ": no Survival/Adventure players online.");
            }
            return;
        }

        int maxNearby = config.getExtraSpawnMaxNearbyHostiles();
        int perWave = config.getExtraSpawnMobsPerWave();
        int minDist = config.getExtraSpawnMinDist();
        int maxDist = config.getExtraSpawnMaxDist();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        for (Player player : candidates) {
            Location pLoc = player.getLocation();
            if (!plugin.getMobFarmDetector().isLocationEligible(pLoc)) {
                if (config.isDebugLogging()) {
                    plugin.getLogger().info("[Debug] Wave skipped for " + player.getName() + ": inside spawn-safe-radius or ProtectedSafeZone.");
                }
                continue;
            }

            long nearbyHostiles = player.getNearbyEntities(32, 10, 32).stream()
                    .filter(e -> e instanceof Monster)
                    .count();
            if (nearbyHostiles >= maxNearby) {
                if (config.isDebugLogging()) {
                    plugin.getLogger().info("[Debug] Wave skipped for " + player.getName() + ": nearby hostiles (" + nearbyHostiles + ") >= " + maxNearby);
                }
                continue;
            }

            int spawned = 0;
            int maxAttempts = Math.max(12, perWave * 8);
            for (int attempt = 0; attempt < maxAttempts && spawned < perWave; attempt++) {
                double angle = rnd.nextDouble(0, Math.PI * 2.0);
                double dist = rnd.nextDouble(minDist, maxDist);
                int sx = (int) Math.floor(pLoc.getX() + Math.cos(angle) * dist);
                int sz = (int) Math.floor(pLoc.getZ() + Math.sin(angle) * dist);

                if (!world.isChunkLoaded(sx >> 4, sz >> 4)) {
                    continue;
                }

                Location spawnLoc = findSafeSpawnNearY(world, sx, pLoc.getBlockY(), sz);
                if (spawnLoc == null) {
                    continue;
                }
                // Check eligibility on the ACTUAL spawnLoc so waves never spawn inside spawn-safe-radius or SafeZones!
                if (!plugin.getMobFarmDetector().isLocationEligible(spawnLoc)) {
                    continue;
                }

                EntityType type = WAVE_SPAWN_TYPES[rnd.nextInt(WAVE_SPAWN_TYPES.length)];
                Entity ent = world.spawnEntity(spawnLoc, type);
                if (ent instanceof Monster monster && monster.isValid() && !monster.isDead()) {
                    plugin.getBloodMobFactory().enhanceWaveMob(monster, session.getNightId());
                    spawned++;
                }
            }
            if (config.isDebugLogging()) {
                plugin.getLogger().info("[Debug] Wave for " + player.getName() + " spawned " + spawned + "/" + perWave + " Blood Moon mobs.");
            }
        }
    }

    private Location findSafeSpawnNearY(World world, int x, int refY, int z) {
        int minY = Math.max(world.getMinHeight() + 1, refY - 8);
        int maxY = Math.min(world.getMaxHeight() - 4, refY + 8);
        for (int y = refY; y <= maxY; y++) {
            if (isValidSpawnSpot(world, x, y, z)) {
                return new Location(world, x + 0.5, y, z + 0.5);
            }
        }
        for (int y = refY - 1; y >= minY; y--) {
            if (isValidSpawnSpot(world, x, y, z)) {
                return new Location(world, x + 0.5, y, z + 0.5);
            }
        }
        // Fallback for steep TerraformGenerator hills/forests: scan down through tree canopies to true ground
        int topY = world.getHighestBlockYAt(x, z);
        int floorMinY = Math.max(world.getMinHeight() + 1, Math.max(topY - 20, refY - 24));
        for (int groundY = topY; groundY >= floorMinY; groundY--) {
            if (Math.abs((groundY + 1) - refY) > 24) {
                continue;
            }
            Block candidateFloor = world.getBlockAt(x, groundY, z);
            if (candidateFloor.isPassable() || Tag.LEAVES.isTagged(candidateFloor.getType())) {
                continue;
            }
            if (groundY + 1 < world.getMaxHeight() - 4 && isValidSpawnSpot(world, x, groundY + 1, z)) {
                return new Location(world, x + 0.5, groundY + 1, z + 0.5);
            }
            break;
        }
        return null;
    }

    /**
     * Ensures solid non-leaf floor, dark block light (<= 7, never spawns inside torch-lit bedrooms!),
     * and 3-block vertical clearance for scaled Mutants.
     */
    private boolean isValidSpawnSpot(World world, int x, int y, int z) {
        Block floor = world.getBlockAt(x, y - 1, z);
        Block feet = world.getBlockAt(x, y, z);
        Block head = world.getBlockAt(x, y + 1, z);
        Block tall = world.getBlockAt(x, y + 2, z);
        return floor.getType().isSolid()
                && !floor.isLiquid()
                && !Tag.LEAVES.isTagged(floor.getType())
                && feet.isPassable() && !feet.isLiquid()
                && head.isPassable() && !head.isLiquid()
                && tall.isPassable() && !tall.isLiquid()
                && feet.getLightFromBlocks() <= 7;
    }
}
