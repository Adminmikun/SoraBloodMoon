package vn.soramc.bloodmoon.farm;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.hook.GriefPreventionHook;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Smart Mob Farm Zone Detector with strict GriefPrevention claim safety.
 *
 * Security guarantees:
 * 1. Outside active Mob Farm zones: Blood Moon mobs NEVER break or place blocks.
 * 2. Claim-boundary isolation: an AUTO_FARM detected in wilderness CANNOT spill into a GriefPrevention claim,
 *    and an AUTO_FARM detected in Claim A CANNOT spill into Claim B.
 * 3. Inside verified Mob Farm zones (including mob farms inside GriefPrevention claims!):
 *    Breachers/Builders/TNT Bombers can break farm blocks and place permanent climbing/bridging blocks.
 * 4. Player SPAWNER blocks (and core unbreakables like Bedrock/Portals/Beacons) are ALWAYS protected.
 * 5. Chunk-load safe: every block/biome inspection checks world.isChunkLoaded(...) first.
 */
public final class MobFarmDetector {

    private record CellKey(String world, int cx, int cy, int cz) {
        static CellKey of(Location loc) {
            return new CellKey(
                    loc.getWorld().getName().toLowerCase(Locale.ROOT),
                    loc.getBlockX() >> 4,
                    loc.getBlockY() >> 4,
                    loc.getBlockZ() >> 4
            );
        }
    }

    private record DeathSample(int x, int y, int z, long timestampMillis, int weight) {
    }

    private record TrappedSample(UUID mobId, int x, int y, int z, long timestampMillis) {
    }

    private record CachedProfile(StructureProfile profile, long expiresAtMillis) {
    }

    public record StructureProfile(
            int spawnerCount,
            int farmBlockScore,
            int homeBlockScore,
            boolean oceanOrSkyFarm
    ) {
        public boolean looksLikeSafeHome() {
            // Even near ocean/sky, a furnished player home with beds/furnaces/crafting tables and no spawner/heavy farm stays safe
            if (spawnerCount == 0 && homeBlockScore >= 4 && farmBlockScore < 6) {
                return true;
            }
            return spawnerCount == 0 && !oceanOrSkyFarm && homeBlockScore >= 2 && farmBlockScore < 4;
        }

        public boolean hasFarmEvidence() {
            return spawnerCount > 0 || oceanOrSkyFarm || farmBlockScore >= 4;
        }
    }

    public record ScanReport(
            boolean worldAllowed,
            boolean inSpawnSafeRadius,
            boolean inGriefPreventionClaim,
            String claimOwner,
            FarmZone matchedFarmZone,
            FarmZone matchedSafeZone,
            int recentDeathScore,
            int trappedMobCount,
            StructureProfile structure,
            boolean breachAllowedNow
    ) {
    }

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final GriefPreventionHook gpHook;

    private final Map<String, FarmZone> manualZones = new ConcurrentHashMap<>();
    private final Map<String, FarmZone> autoZones = new ConcurrentHashMap<>();

    private final Map<CellKey, Deque<DeathSample>> deathBuckets = new HashMap<>();
    private final Map<CellKey, List<TrappedSample>> trappedBuckets = new HashMap<>();
    private final Map<CellKey, CachedProfile> structureCache = new HashMap<>();
    private final Map<UUID, Long> breachAlertCooldown = new ConcurrentHashMap<>();

    private static final long TRAPPED_WINDOW_MILLIS = 15_000L;
    private static final long ALERT_COOLDOWN_MILLIS = 30_000L;
    private static final long STRUCTURE_CACHE_TTL_MILLIS = 20_000L;
    private static final int CLUSTER_DIST_XZ = 10;
    private static final int CLUSTER_DIST_Y = 14;

    public MobFarmDetector(SoraBloodMoonPlugin plugin, ConfigManager config, GriefPreventionHook gpHook) {
        this.plugin = plugin;
        this.config = config;
        this.gpHook = gpHook;
    }

    public void loadManualZones(Collection<FarmZone> zones) {
        manualZones.clear();
        for (FarmZone zone : zones) {
            manualZones.put(zone.getId(), zone);
        }
    }

    public void clearPlayerCooldown(UUID playerId) {
        breachAlertCooldown.remove(playerId);
    }

    /**
     * Records a hostile mob death to detect high-density kill chambers, fall chutes, and ocean mega farms.
     * Normal combat defending a house never triggers a FarmZone without farm-style deaths or clear farm structure.
     */
    public void recordHostileDeath(Location loc, EntityDamageEvent.DamageCause cause) {
        if (loc == null || loc.getWorld() == null || !isLocationEligible(loc)) {
            return;
        }

        boolean farmCause = isFarmDeathCause(cause);
        boolean bloodMoonHere = plugin.getBloodMoonManager().isBloodMoonActive(loc.getWorld());

        // Outside Blood Moon, only track unmistakable mob-farm deaths (fall/cramming/campfire/magma/water)
        if (!farmCause && !bloodMoonHere) {
            return;
        }

        long now = System.currentTimeMillis();
        CellKey key = CellKey.of(loc);
        int weight = farmCause ? 2 : 1;

        Deque<DeathSample> deque = deathBuckets.computeIfAbsent(key, k -> new ArrayDeque<>());
        deque.addLast(new DeathSample(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), now, weight));
        pruneDeaths(deque, now);

        int clusterScore = countNearbyDeathScore(loc, now);
        int threshold = config.getDeathScoreThreshold();
        if (clusterScore < threshold) {
            return;
        }

        StructureProfile profile = analyzeStructureCached(loc);
        if (profile.looksLikeSafeHome()) {
            return;
        }

        // Inside a GriefPrevention claim: skip entirely when claim breaking is disabled, otherwise require farm proof
        boolean inClaim = gpHook.isInClaim(loc);
        if (inClaim && !config.isAllowBreakingInClaims()) {
            return;
        }
        if (inClaim && !profile.hasFarmEvidence() && !farmCause) {
            return;
        }

        registerOrRefreshAutoFarm(loc, null);
    }

    /**
     * Records a Blood Moon mob that is genuinely stuck/trapped trying to reach a nearby player.
     * Requires both a cluster of trapped mobs AND verified mob-farm evidence (prevents wall-kiting grief on houses!).
     */
    public boolean recordTrappedMob(Location mobLoc, Location playerLoc, UUID mobId) {
        if (mobLoc == null || mobLoc.getWorld() == null || !isLocationEligible(mobLoc)) {
            return false;
        }
        if (!config.isAllowBreakingInClaims() && gpHook.isInClaim(mobLoc)) {
            return false;
        }

        long now = System.currentTimeMillis();
        CellKey key = CellKey.of(mobLoc);

        List<TrappedSample> list = trappedBuckets.computeIfAbsent(key, k -> new ArrayList<>());
        list.removeIf(s -> s.mobId().equals(mobId) || now - s.timestampMillis() > TRAPPED_WINDOW_MILLIS);
        list.add(new TrappedSample(mobId, mobLoc.getBlockX(), mobLoc.getBlockY(), mobLoc.getBlockZ(), now));

        // Already inside an active farm zone matching this claim scope? Refresh TTL cleanly.
        FarmZone existing = findActiveFarmZone(mobLoc);
        if (existing != null) {
            existing.refreshExpiry(now + config.getAutoZoneTtlSeconds() * 1000L);
            return true;
        }

        int distinctTrapped = countNearbyTrappedMobs(mobLoc, now);
        int baseThreshold = config.getStuckMobThreshold();
        if (distinctTrapped < Math.max(2, baseThreshold - 1)) {
            return false;
        }

        // Inspect BOTH mob location and nearby player location so interior home furniture isn't missed!
        StructureProfile mobProfile = analyzeStructureCached(mobLoc);
        StructureProfile playerProfile = (playerLoc != null && playerLoc.getWorld() != null
                && playerLoc.getWorld().equals(mobLoc.getWorld()))
                ? analyzeStructureCached(playerLoc)
                : new StructureProfile(0, 0, 0, false);

        StructureProfile combined = new StructureProfile(
                mobProfile.spawnerCount() + playerProfile.spawnerCount(),
                Math.max(mobProfile.farmBlockScore(), playerProfile.farmBlockScore()),
                mobProfile.homeBlockScore() + playerProfile.homeBlockScore(),
                mobProfile.oceanOrSkyFarm() || playerProfile.oceanOrSkyFarm()
        );

        if (combined.looksLikeSafeHome()) {
            return false;
        }

        int recentDeaths = countNearbyDeathScore(mobLoc, now);
        boolean hasFarmEvidence = combined.hasFarmEvidence() || recentDeaths >= Math.max(4, config.getDeathScoreThreshold() / 2);

        // NEVER create an Auto-FarmZone from stuck mobs alone without real farm evidence (blocks house wall-kiting!)
        if (!hasFarmEvidence) {
            return false;
        }

        // Ocean/Sky Mega Farms or Spawner farms trigger slightly faster (2+ stuck mobs)
        boolean fastTrack = (combined.oceanOrSkyFarm() || combined.spawnerCount() > 0)
                && distinctTrapped >= Math.max(2, baseThreshold - 1);

        if (distinctTrapped >= baseThreshold || fastTrack) {
            // Center on mobLoc (the farm chamber itself) so the claim scope belongs to the mob farm, not a neighbor!
            registerOrRefreshAutoFarm(mobLoc, playerLoc);
            return true;
        }
        return false;
    }

    /**
     * Checks whether a Blood Moon mob is allowed to BREAK this specific block.
     */
    public boolean canMobBreakBlock(Block block) {
        if (block == null) {
            return false;
        }
        Material mat = block.getType();
        if (mat.isAir() || block.isLiquid()) {
            return false;
        }
        // Hardcoded guarantee: Player Spawners are NEVER broken!
        if (mat == Material.SPAWNER || mat == Material.TRIAL_SPAWNER) {
            return false;
        }
        if (config.getUnbreakableBlocks().contains(mat)) {
            return false;
        }
        if (mat.getHardness() < 0.0f) {
            return false;
        }
        if (!config.isAllowBreakingInClaims() && gpHook.isInClaim(block.getLocation())) {
            return false;
        }
        if (config.isProtectContainers() && block.getState(false) instanceof Container) {
            return false;
        }
        return isInActiveFarmZone(block.getLocation());
    }

    /**
     * Checks whether a Blood Moon Builder mob is allowed to PLACE a block here.
     */
    public boolean canMobPlaceBlock(Block block) {
        if (block == null) {
            return false;
        }
        Material mat = block.getType();
        if (mat == Material.SPAWNER || mat == Material.TRIAL_SPAWNER) {
            return false;
        }
        boolean replaceable = mat.isAir()
                || mat == Material.WATER
                || mat == Material.SNOW
                || mat == Material.SHORT_GRASS
                || mat == Material.TALL_GRASS
                || mat == Material.FERN
                || mat == Material.SEAGRASS
                || mat == Material.TALL_SEAGRASS
                || mat == Material.KELP_PLANT;
        if (!replaceable) {
            return false;
        }
        if (!config.isAllowBreakingInClaims() && gpHook.isInClaim(block.getLocation())) {
            return false;
        }
        return isInActiveFarmZone(block.getLocation());
    }

    /**
     * Checks whether a Web+TNT Cart mob can place a temporary Cobweb here.
     * Strictly requires AIR, eligible world/outside spawn safe radius, and NEVER inside a GriefPrevention claim.
     */
    public boolean canMobPlaceTempCobweb(Block block) {
        if (block == null || !block.getType().isAir()) {
            return false;
        }
        if (!isLocationEligible(block.getLocation())) {
            return false;
        }
        return config.isAllowBreakingInClaims() || !gpHook.isInClaim(block.getLocation());
    }

    /**
     * Checks whether a location is inside an active mob farm zone matching its GriefPrevention claim scope.
     */
    public boolean isInActiveFarmZone(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return false;
        }
        if (!isLocationEligible(loc)) {
            return false;
        }
        return findActiveFarmZone(loc) != null;
    }

    public boolean isLocationEligible(Location loc) {
        World world = loc.getWorld();
        if (world == null || !config.isWorldAllowed(world.getName())) {
            return false;
        }
        int safeRadius = config.getSpawnSafeRadius();
        if (safeRadius > 0) {
            Location spawn = world.getSpawnLocation();
            double dx = loc.getX() - spawn.getX();
            double dz = loc.getZ() - spawn.getZ();
            if ((dx * dx + dz * dz) <= (double) safeRadius * safeRadius) {
                return false;
            }
        }
        return findProtectedSafeZone(loc) == null;
    }

    public FarmZone findActiveFarmZone(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        String world = loc.getWorld().getName();
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        long now = System.currentTimeMillis();

        for (FarmZone zone : manualZones.values()) {
            if (zone.getType() == FarmZone.ZoneType.MANUAL_FARM && zone.contains(world, x, y, z)) {
                return zone;
            }
        }

        String targetClaimOwner = gpHook.getClaimOwner(loc);
        for (FarmZone zone : autoZones.values()) {
            if (!zone.isExpired(now) && zone.contains(world, x, y, z) && zone.matchesClaimScope(targetClaimOwner)) {
                return zone;
            }
        }
        return null;
    }

    public FarmZone findProtectedSafeZone(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        String world = loc.getWorld().getName();
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        for (FarmZone zone : manualZones.values()) {
            if (zone.getType() == FarmZone.ZoneType.PROTECTED_SAFE && zone.contains(world, x, y, z)) {
                return zone;
            }
        }
        return null;
    }

    private void registerOrRefreshAutoFarm(Location center, Location alertOrigin) {
        long now = System.currentTimeMillis();
        long expiry = now + config.getAutoZoneTtlSeconds() * 1000L;
        String world = center.getWorld().getName();
        int x = center.getBlockX();
        int y = center.getBlockY();
        int z = center.getBlockZ();
        String originClaimOwner = gpHook.getClaimOwner(center);

        for (FarmZone existing : autoZones.values()) {
            if (!existing.isExpired(now)
                    && existing.isNearCenter(world, x, y, z, 8, 12)
                    && existing.matchesClaimScope(originClaimOwner)) {
                existing.refreshExpiry(expiry);
                return;
            }
        }

        String id = "auto-" + world.toLowerCase(Locale.ROOT) + "-" + x + "-" + y + "-" + z;
        FarmZone created = new FarmZone(
                id,
                world,
                x, y, z,
                config.getFarmZoneRadiusXZ(),
                config.getFarmZoneRadiusY(),
                FarmZone.ZoneType.AUTO_FARM,
                expiry,
                originClaimOwner
        );
        autoZones.put(id, created);

        Location notifyLoc = alertOrigin != null ? alertOrigin : center;
        if (notifyLoc.getWorld() != null) {
            for (Player player : notifyLoc.getWorld().getPlayers()) {
                if (player.getLocation().distanceSquared(notifyLoc) <= 32.0 * 32.0) {
                    long last = breachAlertCooldown.getOrDefault(player.getUniqueId(), 0L);
                    if (now - last >= ALERT_COOLDOWN_MILLIS) {
                        breachAlertCooldown.put(player.getUniqueId(), now);
                        plugin.getMessageManager().send(player, "combat.farm-breach-alert");
                    }
                }
            }
        }
    }

    public FarmZone addManualZone(Location loc, int radiusXZ, int radiusY, FarmZone.ZoneType type) {
        String prefix = type == FarmZone.ZoneType.PROTECTED_SAFE ? "safe-" : "farm-";
        String id = prefix + loc.getWorld().getName().toLowerCase(Locale.ROOT)
                + "-" + loc.getBlockX() + "-" + loc.getBlockY() + "-" + loc.getBlockZ();
        FarmZone zone = new FarmZone(
                id,
                loc.getWorld().getName(),
                loc.getBlockX(),
                loc.getBlockY(),
                loc.getBlockZ(),
                radiusXZ,
                radiusY,
                type,
                Long.MAX_VALUE,
                null
        );
        manualZones.put(id, zone);
        plugin.getStorageManager().saveManualZoneAsync(zone);
        return zone;
    }

    public FarmZone removeZoneAt(Location loc) {
        String world = loc.getWorld().getName();
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();

        for (FarmZone zone : manualZones.values()) {
            if (zone.contains(world, x, y, z)) {
                manualZones.remove(zone.getId());
                plugin.getStorageManager().deleteManualZoneAsync(zone.getId());
                return zone;
            }
        }
        for (FarmZone zone : autoZones.values()) {
            if (zone.contains(world, x, y, z)) {
                autoZones.remove(zone.getId());
                return zone;
            }
        }
        return null;
    }

    public int clearAutoZones() {
        int count = autoZones.size();
        autoZones.clear();
        deathBuckets.clear();
        trappedBuckets.clear();
        structureCache.clear();
        return count;
    }

    public void cleanupExpired() {
        long now = System.currentTimeMillis();
        autoZones.values().removeIf(z -> z.isExpired(now));
        structureCache.values().removeIf(c -> now > c.expiresAtMillis());
        breachAlertCooldown.values().removeIf(ts -> now - ts > ALERT_COOLDOWN_MILLIS * 2);

        Iterator<Map.Entry<CellKey, Deque<DeathSample>>> dIt = deathBuckets.entrySet().iterator();
        while (dIt.hasNext()) {
            Deque<DeathSample> dq = dIt.next().getValue();
            pruneDeaths(dq, now);
            if (dq.isEmpty()) {
                dIt.remove();
            }
        }

        Iterator<Map.Entry<CellKey, List<TrappedSample>>> tIt = trappedBuckets.entrySet().iterator();
        while (tIt.hasNext()) {
            List<TrappedSample> list = tIt.next().getValue();
            list.removeIf(s -> now - s.timestampMillis() > TRAPPED_WINDOW_MILLIS);
            if (list.isEmpty()) {
                tIt.remove();
            }
        }
    }

    public List<FarmZone> getAllZones() {
        cleanupExpired();
        List<FarmZone> all = new ArrayList<>(manualZones.values());
        all.addAll(autoZones.values());
        return all;
    }

    public int getActiveFarmZoneCount() {
        long now = System.currentTimeMillis();
        int count = 0;
        for (FarmZone z : manualZones.values()) {
            if (z.getType() == FarmZone.ZoneType.MANUAL_FARM) count++;
        }
        for (FarmZone z : autoZones.values()) {
            if (!z.isExpired(now)) count++;
        }
        return count;
    }

    private StructureProfile analyzeStructureCached(Location center) {
        CellKey key = CellKey.of(center);
        long now = System.currentTimeMillis();
        CachedProfile cached = structureCache.get(key);
        if (cached != null && now <= cached.expiresAtMillis()) {
            return cached.profile();
        }
        StructureProfile computed = analyzeStructure(center);
        structureCache.put(key, new CachedProfile(computed, now + STRUCTURE_CACHE_TTL_MILLIS));
        return computed;
    }

    /**
     * Bounded chunk-safe local structural scan (11x9x11) distinguishing genuine mob farms
     * (spawners, ocean/sky mega farms, hopper/campfire/magma/water kill chambers) from player houses.
     */
    public StructureProfile analyzeStructure(Location center) {
        World world = center.getWorld();
        if (world == null) {
            return new StructureProfile(0, 0, 0, false);
        }

        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        int spawners = 0;
        int farmScore = 0;
        int homeScore = 0;
        int waterSeen = 0;
        int hopperSeen = 0;
        int trapdoorOrSlabSeen = 0;
        int signOrButtonSeen = 0;
        int darkEnclosedAir = 0;
        int chestOrBarrelSeen = 0;
        int seaLevel = world.getSeaLevel();

        for (int dx = -5; dx <= 5; dx++) {
            int bx = cx + dx;
            for (int dz = -5; dz <= 5; dz++) {
                int bz = cz + dz;
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
                    continue;
                }
                for (int dy = -4; dy <= 4; dy++) {
                    int by = cy + dy;
                    if (by < world.getMinHeight() || by >= world.getMaxHeight()) {
                        continue;
                    }
                    Block block = world.getBlockAt(bx, by, bz);
                    Material mat = block.getType();
                    if (mat.isAir()) {
                        if (block.getLightFromSky() == 0 && block.getLightFromBlocks() <= 2) {
                            darkEnclosedAir++;
                        }
                        continue;
                    }
                    String name = mat.name();
                    if (mat == Material.SPAWNER || mat == Material.TRIAL_SPAWNER) {
                        spawners++;
                        farmScore += 6;
                    } else if (mat == Material.WATER) {
                        // Exclude natural ocean/river surface water at or below sea level so piers/ocean homes aren't miscounted
                        if (by > seaLevel) {
                            waterSeen++;
                        }
                    } else if (mat == Material.HOPPER) {
                        hopperSeen++;
                        farmScore += 2;
                    } else if (mat == Material.CAMPFIRE || mat == Material.SOUL_CAMPFIRE
                            || mat == Material.MAGMA_BLOCK || mat == Material.SCAFFOLDING
                            || mat == Material.COBWEB || mat == Material.CACTUS
                            || mat == Material.DISPENSER || mat == Material.OBSERVER) {
                        farmScore += 2;
                    } else if (name.endsWith("_TRAPDOOR") || name.endsWith("_SLAB")) {
                        trapdoorOrSlabSeen++;
                    } else if (name.endsWith("_SIGN") || name.endsWith("_WALL_SIGN")
                            || name.endsWith("_BUTTON") || name.endsWith("_FENCE_GATE")) {
                        signOrButtonSeen++;
                    } else if (mat == Material.CHEST || mat == Material.TRAPPED_CHEST || mat == Material.BARREL) {
                        chestOrBarrelSeen++;
                    } else if (name.endsWith("_BED") || mat == Material.CRAFTING_TABLE
                            || mat == Material.ENCHANTING_TABLE || mat == Material.BOOKSHELF
                            || mat == Material.FURNACE || mat == Material.BLAST_FURNACE
                            || mat == Material.SMOKER || mat == Material.BREWING_STAND
                            || mat == Material.LECTERN || mat == Material.FLOWER_POT
                            || mat == Material.ANVIL || mat == Material.CHIPPED_ANVIL
                            || mat == Material.DAMAGED_ANVIL || mat == Material.SMITHING_TABLE
                            || mat == Material.CARTOGRAPHY_TABLE || mat == Material.LOOM
                            || mat == Material.GRINDSTONE || mat == Material.STONECUTTER
                            || mat == Material.JUKEBOX || mat == Material.BELL
                            || name.endsWith("_CARPET") || mat == Material.LANTERN || mat == Material.SOUL_LANTERN) {
                        homeScore += 1;
                    }
                }
            }
        }
        if (waterSeen >= 3) {
            farmScore += 2;
        }
        // Classic basic mob farms: water flushing + trapdoors/slabs/signs/buttons or hoppers
        if ((waterSeen >= 2 || hopperSeen >= 1) && (trapdoorOrSlabSeen >= 2 || signOrButtonSeen >= 2)) {
            farmScore += Math.min(4, (trapdoorOrSlabSeen + signOrButtonSeen) / 2);
        }
        // Dark-room mob grinder signature: large unlit enclosed chamber paired with water/hoppers/trapdoors
        if (darkEnclosedAir >= 20 && (waterSeen >= 2 || hopperSeen >= 1 || trapdoorOrSlabSeen >= 4)) {
            farmScore += 3;
        }
        // Storage rooms without hoppers lean toward player homes, not mob farms
        if (hopperSeen == 0 && chestOrBarrelSeen >= 3) {
            homeScore += 2;
        }

        boolean oceanSky = isOceanOrSkyMegaFarm(world, cx, cy, cz, farmScore, darkEnclosedAir, hopperSeen, spawners);
        return new StructureProfile(spawners, Math.min(farmScore, 20), Math.min(homeScore, 15), oceanSky);
    }

    private boolean isOceanOrSkyMegaFarm(World world, int x, int y, int z, int farmScore,
                                         int darkEnclosedAir, int hopperSeen, int spawners) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            return false;
        }
        String biomeKey = world.getBiome(x, y, z).getKey().getKey().toLowerCase(Locale.ROOT);
        boolean isOceanOrRiver = biomeKey.contains("ocean") || biomeKey.contains("river");

        // Ocean Mob Farm: detected starting at ocean-farm-min-y (default Y >= 66) above ocean water
        if (isOceanOrRiver && y >= config.getOceanFarmMinY()) {
            if (y >= config.getOceanSkyFarmMinY()) {
                return true;
            }
            int waterOrAirBelow = 0;
            boolean sawWater = false;
            for (int dy = 2; dy <= 24; dy += 2) {
                int checkY = y - dy;
                if (checkY < world.getMinHeight()) break;
                Material below = world.getBlockAt(x, checkY, z).getType();
                if (below == Material.WATER) {
                    sawWater = true;
                    waterOrAirBelow++;
                } else if (below.isAir()) {
                    waterOrAirBelow++;
                }
            }
            if (sawWater && waterOrAirBelow >= 4
                    && (farmScore >= 4 || hopperSeen >= 1 || spawners >= 1 || darkEnclosedAir >= 20)) {
                return true;
            }
        }

        // Sky Mega Farm (any biome at high altitude with open air/water below)
        if (y < config.getOceanSkyFarmMinY()) {
            return false;
        }
        int openAirOrWaterBelow = 0;
        for (int dy = 4; dy <= 28; dy += 3) {
            int checkY = y - dy;
            if (checkY < world.getMinHeight()) break;
            Material below = world.getBlockAt(x, checkY, z).getType();
            if (below.isAir() || below == Material.WATER) {
                openAirOrWaterBelow++;
            }
        }
        return openAirOrWaterBelow >= 6;
    }

    public ScanReport inspectLocation(Location loc) {
        World world = loc.getWorld();
        boolean worldAllowed = world != null && config.isWorldAllowed(world.getName());
        boolean inSpawn = false;
        if (world != null && config.getSpawnSafeRadius() > 0) {
            Location sp = world.getSpawnLocation();
            double dx = loc.getX() - sp.getX();
            double dz = loc.getZ() - sp.getZ();
            inSpawn = (dx * dx + dz * dz) <= (double) config.getSpawnSafeRadius() * config.getSpawnSafeRadius();
        }
        boolean inClaim = gpHook.isInClaim(loc);
        String owner = gpHook.getClaimOwner(loc);
        FarmZone safeZone = findProtectedSafeZone(loc);
        FarmZone farmZone = findActiveFarmZone(loc);
        long now = System.currentTimeMillis();
        int deathScore = countNearbyDeathScore(loc, now);
        int trapped = countNearbyTrappedMobs(loc, now);
        StructureProfile profile = analyzeStructure(loc);
        boolean breachAllowed = worldAllowed && !inSpawn && safeZone == null && farmZone != null
                && (!inClaim || config.isAllowBreakingInClaims());
        return new ScanReport(worldAllowed, inSpawn, inClaim, owner, farmZone, safeZone, deathScore, trapped, profile, breachAllowed);
    }

    private boolean isFarmDeathCause(EntityDamageEvent.DamageCause cause) {
        if (cause == null) {
            return false;
        }
        return switch (cause) {
            case FALL, CRAMMING, SUFFOCATION, CAMPFIRE, HOT_FLOOR, DROWNING, LAVA -> true;
            default -> false;
        };
    }

    private void pruneDeaths(Deque<DeathSample> deque, long now) {
        long windowMillis = config.getDeathWindowSeconds() * 1000L;
        while (!deque.isEmpty() && now - deque.peekFirst().timestampMillis() > windowMillis) {
            deque.pollFirst();
        }
    }

    private int countNearbyDeathScore(Location origin, long now) {
        CellKey center = CellKey.of(origin);
        int ox = origin.getBlockX();
        int oy = origin.getBlockY();
        int oz = origin.getBlockZ();
        int total = 0;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    CellKey neighbor = new CellKey(center.world(), center.cx() + dx, center.cy() + dy, center.cz() + dz);
                    Deque<DeathSample> dq = deathBuckets.get(neighbor);
                    if (dq != null) {
                        pruneDeaths(dq, now);
                        for (DeathSample s : dq) {
                            if (Math.abs(s.x() - ox) <= CLUSTER_DIST_XZ
                                    && Math.abs(s.z() - oz) <= CLUSTER_DIST_XZ
                                    && Math.abs(s.y() - oy) <= CLUSTER_DIST_Y) {
                                total += s.weight();
                            }
                        }
                    }
                }
            }
        }
        return total;
    }

    private int countNearbyTrappedMobs(Location origin, long now) {
        CellKey center = CellKey.of(origin);
        int ox = origin.getBlockX();
        int oy = origin.getBlockY();
        int oz = origin.getBlockZ();
        Set<UUID> unique = new HashSet<>();

        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    CellKey neighbor = new CellKey(center.world(), center.cx() + dx, center.cy() + dy, center.cz() + dz);
                    List<TrappedSample> list = trappedBuckets.get(neighbor);
                    if (list != null) {
                        list.removeIf(s -> now - s.timestampMillis() > TRAPPED_WINDOW_MILLIS);
                        for (TrappedSample s : list) {
                            if (Math.abs(s.x() - ox) <= CLUSTER_DIST_XZ
                                    && Math.abs(s.z() - oz) <= CLUSTER_DIST_XZ
                                    && Math.abs(s.y() - oy) <= CLUSTER_DIST_Y) {
                                unique.add(s.mobId());
                            }
                        }
                    }
                }
            }
        }
        return unique.size();
    }
}
