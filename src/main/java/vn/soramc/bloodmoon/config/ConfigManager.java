package vn.soramc.bloodmoon.config;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.mob.BloodMobType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Typed configuration accessor for config.yml.
 */
public final class ConfigManager {

    private final SoraBloodMoonPlugin plugin;

    private static final Set<String> DEFAULT_IGNORED_PDC_NAMESPACES = Set.of(
            "elitemobs", "mythicmobs", "modelengine", "itemsadder", "oraxen", "nexo",
            "citizens", "shopkeepers", "sorapet", "levelledmobs", "boss"
    );

    private volatile Set<String> enabledWorlds = Set.of("world");
    private volatile Set<String> excludedWorlds = Set.of("world_spawn", "world_nether", "world_the_end");
    private volatile Set<String> ignoredPdcNamespaces = DEFAULT_IGNORED_PDC_NAMESPACES;
    private volatile Set<Material> unbreakableBlocks = EnumSet.of(Material.SPAWNER, Material.BEDROCK);
    private volatile List<Material> builderBlocks = List.of(Material.COBBLESTONE, Material.COBBLED_DEEPSLATE);
    private volatile List<RareDropEntry> rareDropPool = List.of();
    private volatile int cachedKillsRequired = 10;

    public record RareDropEntry(Material material, int amount, int weight) {
    }

    public ConfigManager(SoraBloodMoonPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();
        this.cachedKillsRequired = Math.max(1, cfg.getInt("rewards.kill-milestone.kills-required", 10));

        Set<String> enabled = new HashSet<>();
        for (String w : cfg.getStringList("general.enabled-worlds")) {
            if (w != null && !w.isBlank()) {
                enabled.add(w.toLowerCase(Locale.ROOT));
            }
        }
        this.enabledWorlds = Collections.unmodifiableSet(enabled);

        Set<String> excluded = new HashSet<>();
        for (String w : cfg.getStringList("general.excluded-worlds")) {
            if (w != null && !w.isBlank()) {
                excluded.add(w.toLowerCase(Locale.ROOT));
            }
        }
        this.excludedWorlds = Collections.unmodifiableSet(excluded);

        if (cfg.isList("mobs.ignored-pdc-namespaces")) {
            Set<String> ignoredNs = new HashSet<>();
            for (String ns : cfg.getStringList("mobs.ignored-pdc-namespaces")) {
                if (ns != null && !ns.isBlank()) {
                    ignoredNs.add(ns.trim().toLowerCase(Locale.ROOT));
                }
            }
            this.ignoredPdcNamespaces = Collections.unmodifiableSet(ignoredNs);
        } else {
            this.ignoredPdcNamespaces = DEFAULT_IGNORED_PDC_NAMESPACES;
        }

        EnumSet<Material> unbreak = EnumSet.noneOf(Material.class);
        // Hard-protected blocks: player SPAWNERS and core indestructible blocks are NEVER broken.
        unbreak.add(Material.SPAWNER);
        unbreak.add(Material.TRIAL_SPAWNER);
        unbreak.add(Material.BEDROCK);
        unbreak.add(Material.BARRIER);
        unbreak.add(Material.END_PORTAL_FRAME);
        unbreak.add(Material.END_PORTAL);
        unbreak.add(Material.END_GATEWAY);
        unbreak.add(Material.NETHER_PORTAL);
        for (String raw : cfg.getStringList("mob-farm-detection.unbreakable-blocks")) {
            Material mat = Material.matchMaterial(raw);
            if (mat != null) {
                unbreak.add(mat);
            }
        }
        this.unbreakableBlocks = Collections.unmodifiableSet(unbreak);

        List<Material> bBlocks = new ArrayList<>();
        for (String raw : cfg.getStringList("mobs.apocalypse-ai.builder-blocks")) {
            Material mat = Material.matchMaterial(raw);
            if (mat != null && mat.isBlock() && mat.isSolid()) {
                bBlocks.add(mat);
            }
        }
        if (bBlocks.isEmpty()) {
            bBlocks.add(Material.COBBLESTONE);
            bBlocks.add(Material.NETHERRACK);
        }
        this.builderBlocks = Collections.unmodifiableList(bBlocks);

        List<RareDropEntry> pool = new ArrayList<>();
        for (String line : cfg.getStringList("rewards.rare-drop.pool")) {
            String[] parts = line.split(":");
            if (parts.length >= 3) {
                Material mat = Material.matchMaterial(parts[0].trim());
                if (mat != null && mat.isItem()) {
                    try {
                        int amt = Math.max(1, Integer.parseInt(parts[1].trim()));
                        int weight = Math.max(1, Integer.parseInt(parts[2].trim()));
                        pool.add(new RareDropEntry(mat, amt, weight));
                    } catch (NumberFormatException ignored) {
                        plugin.getLogger().warning("Invalid rare-drop entry in config.yml: " + line);
                    }
                }
            }
        }
        this.rareDropPool = Collections.unmodifiableList(pool);
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    public boolean isWorldAllowed(String worldName) {
        if (worldName == null) {
            return false;
        }
        String lower = worldName.toLowerCase(Locale.ROOT);
        if (excludedWorlds.contains(lower)) {
            return false;
        }
        return enabledWorlds.isEmpty() || enabledWorlds.contains(lower);
    }

    public boolean isWorldExcluded(String worldName) {
        return worldName == null || excludedWorlds.contains(worldName.toLowerCase(Locale.ROOT));
    }

    public Set<String> getEnabledWorlds() {
        return enabledWorlds;
    }

    public int getSpawnSafeRadius() {
        return Math.max(0, cfg().getInt("general.spawn-safe-radius", 96));
    }

    public boolean isDisableBedSleep() {
        return cfg().getBoolean("general.disable-bed-sleep", true);
    }

    public boolean isForceNightOnAdminStart() {
        return cfg().getBoolean("general.force-night-on-admin-start", true);
    }

    public boolean isDespawnSpecialMobsOnEnd() {
        return cfg().getBoolean("general.despawn-special-mobs-on-end", true);
    }

    public boolean isAmbientParticles() {
        return cfg().getBoolean("general.ambient-particles", true);
    }

    public boolean isDebugLogging() {
        return cfg().getBoolean("general.debug-logging", false);
    }

    public Set<String> getIgnoredPdcNamespaces() {
        return ignoredPdcNamespaces;
    }

    // Schedule
    public boolean isAutoTrigger() {
        return cfg().getBoolean("schedule.auto-trigger", true);
    }

    public int getMinOnlinePlayers() {
        return Math.max(0, cfg().getInt("schedule.min-online-players", 1));
    }

    public double getNightlyChance() {
        return clamp01(cfg().getDouble("schedule.nightly-chance", 0.25));
    }

    public int getMinNightsBetween() {
        return Math.max(0, cfg().getInt("schedule.min-nights-between", 2));
    }

    public int getGuaranteedEveryNNights() {
        return Math.max(0, cfg().getInt("schedule.guaranteed-every-n-nights", 5));
    }

    public int getMaxBloodMoonsPerRealDay() {
        return Math.max(0, cfg().getInt("schedule.max-bloodmoons-per-real-day", 2));
    }

    public int getDefaultManualDurationSeconds() {
        return Math.max(0, cfg().getInt("schedule.default-manual-duration-seconds", 600));
    }

    // Mob Farm Detection
    public boolean isAllowBreakingInClaims() {
        return cfg().getBoolean("mob-farm-detection.allow-breaking-in-claims", false);
    }

    public int getFarmZoneRadiusXZ() {
        return Math.max(4, cfg().getInt("mob-farm-detection.zone-radius-xz", 14));
    }

    public int getFarmZoneRadiusY() {
        return Math.max(4, cfg().getInt("mob-farm-detection.zone-radius-y", 22));
    }

    public int getAutoZoneTtlSeconds() {
        return Math.max(30, cfg().getInt("mob-farm-detection.auto-zone-ttl-seconds", 480));
    }

    public int getDeathWindowSeconds() {
        return Math.max(30, cfg().getInt("mob-farm-detection.death-window-seconds", 180));
    }

    public int getDeathScoreThreshold() {
        return Math.max(3, cfg().getInt("mob-farm-detection.death-score-threshold", 10));
    }

    public int getStuckMobThreshold() {
        return Math.max(2, cfg().getInt("mob-farm-detection.stuck-mob-threshold", 3));
    }

    public int getOceanFarmMinY() {
        return cfg().getInt("mob-farm-detection.ocean-farm-min-y", 66);
    }

    public int getOceanSkyFarmMinY() {
        return cfg().getInt("mob-farm-detection.ocean-sky-farm-min-y", 95);
    }

    public boolean isPlacedBlocksPersist() {
        return cfg().getBoolean("mob-farm-detection.placed-blocks-persist", true);
    }

    public boolean isProtectContainers() {
        return cfg().getBoolean("mob-farm-detection.protect-containers", false);
    }

    public Set<Material> getUnbreakableBlocks() {
        return unbreakableBlocks;
    }

    // Mobs
    public boolean isAffectSpawnerMobs() {
        return cfg().getBoolean("mobs.affect-spawner-mobs", true);
    }

    public boolean isExtraSpawnEnabled() {
        return cfg().getBoolean("mobs.extra-spawn.enabled", true);
    }

    public int getExtraSpawnIntervalSeconds() {
        return Math.max(4, cfg().getInt("mobs.extra-spawn.interval-seconds", 12));
    }

    public int getExtraSpawnMaxNearbyHostiles() {
        return Math.max(5, cfg().getInt("mobs.extra-spawn.max-nearby-hostiles", 22));
    }

    public int getExtraSpawnMobsPerWave() {
        return Math.max(1, cfg().getInt("mobs.extra-spawn.mobs-per-wave-per-player", 2));
    }

    public int getExtraSpawnMinDist() {
        return Math.max(8, cfg().getInt("mobs.extra-spawn.min-distance", 14));
    }

    public int getExtraSpawnMaxDist() {
        return Math.max(getExtraSpawnMinDist() + 4, cfg().getInt("mobs.extra-spawn.max-distance", 28));
    }

    public double getBaseHealthMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.base-buffs.health-multiplier", 2.8));
    }

    public double getBaseMinScale() {
        return Math.max(0.8, Math.min(2.5, cfg().getDouble("mobs.base-buffs.min-scale", 1.08)));
    }

    public double getBaseMaxScale() {
        return Math.max(getBaseMinScale(), Math.min(3.0, cfg().getDouble("mobs.base-buffs.max-scale", 1.22)));
    }

    public double getBaseDamageMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.base-buffs.damage-multiplier", 1.6));
    }

    public double getBaseSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.base-buffs.speed-multiplier", 1.22));
    }

    public double getBaseFollowRange() {
        return Math.max(16.0, cfg().getDouble("mobs.base-buffs.follow-range", 40.0));
    }

    public double getBaseKnockbackResistance() {
        return clamp01(cfg().getDouble("mobs.base-buffs.knockback-resistance", 0.25));
    }

    public double getBreacherChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.breacher", 0.26));
    }

    public double getBuilderChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.builder", 0.20));
    }

    public double getTntBomberChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.tnt-bomber", 0.10));
    }

    public double getMaceElytraChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.mace-elytra", 0.07));
    }

    public double getSpearDasherChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.spear-dasher", 0.08));
    }

    public double getWebCartBomberChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.web-cart-bomber", 0.07));
    }

    public double getLightningDrownedChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.lightning-drowned", 0.08));
    }

    public double getNetherpotZombieChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.netherpot-zombie", 0.07));
    }

    public double getMutantChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.mutant", 0.08));
    }

    public double getTitanChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.titan", 0.05));
    }

    public double getBloodWitchChance() {
        return clamp01(cfg().getDouble("mobs.special-chances.blood-witch", 0.06));
    }

    // Mob Totems (1-5)
    public boolean isMobTotemsEnabled() {
        return cfg().getBoolean("mobs.totem-mobs.enabled", true);
    }

    public double getMobTotemNormalChance() {
        return clamp01(cfg().getDouble("mobs.totem-mobs.normal-chance", 0.25));
    }

    public double getMobTotemMutantChance() {
        return clamp01(cfg().getDouble("mobs.totem-mobs.mutant-chance", 0.65));
    }

    public double getMobTotemTitanChance() {
        return clamp01(cfg().getDouble("mobs.totem-mobs.titan-chance", 0.85));
    }

    public int getMobTotemMin() {
        return Math.max(1, Math.min(5, cfg().getInt("mobs.totem-mobs.min-totems", 1)));
    }

    public int getMobTotemMax() {
        return Math.max(getMobTotemMin(), Math.min(5, cfg().getInt("mobs.totem-mobs.max-totems", 5)));
    }

    // Mace Elytra Zombie
    public double getMaceHealthMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.mace-elytra.health-multiplier", 3.4));
    }

    public double getMaceScale() {
        return Math.max(1.0, Math.min(2.5, cfg().getDouble("mobs.mace-elytra.scale", 1.20)));
    }

    public double getMaceDamageMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.mace-elytra.damage-multiplier", 1.3));
    }

    public double getMaceSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.mace-elytra.speed-multiplier", 1.25));
    }

    public int getMaceLaunchCooldownSeconds() {
        return Math.max(3, cfg().getInt("mobs.mace-elytra.launch-cooldown-seconds", 10));
    }

    public double getMaceLaunchVelocityY() {
        return Math.max(0.8, Math.min(2.2, cfg().getDouble("mobs.mace-elytra.launch-velocity-y", 1.30)));
    }

    public double getMaceDiveSpeed() {
        return Math.max(0.8, Math.min(2.4, cfg().getDouble("mobs.mace-elytra.dive-speed", 1.40)));
    }

    public double getMaceMaxSmashDamage() {
        return Math.max(6.0, Math.min(60.0, cfg().getDouble("mobs.mace-elytra.max-smash-damage", 16.0)));
    }

    public int getMaceMaxArmorDurabilityDamagePerHit() {
        return Math.max(-1, cfg().getInt("mobs.mace-elytra.max-armor-durability-damage-per-hit", 5));
    }

    // Spear Dasher
    public double getSpearHealthMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.spear-dasher.health-multiplier", 3.6));
    }

    public double getSpearDamageMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.spear-dasher.damage-multiplier", 1.5));
    }

    public double getSpearSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.spear-dasher.speed-multiplier", 1.32));
    }

    public double getSpearScale() {
        return Math.max(1.0, Math.min(2.5, cfg().getDouble("mobs.spear-dasher.scale", 1.20)));
    }

    public int getSpearDashCooldownSeconds() {
        return Math.max(2, cfg().getInt("mobs.spear-dasher.dash-cooldown-seconds", 4));
    }

    public double getSpearDashSpeed() {
        return Math.max(0.8, Math.min(2.4, cfg().getDouble("mobs.spear-dasher.dash-speed", 1.45)));
    }

    public double getSpearStrafeSpeed() {
        return Math.max(0.5, Math.min(2.0, cfg().getDouble("mobs.spear-dasher.strafe-speed", 1.05)));
    }

    public double getSpearDashDamage() {
        return Math.max(4.0, Math.min(40.0, cfg().getDouble("mobs.spear-dasher.dash-damage", 11.0)));
    }

    // Web + TNT Minecart Bomber
    public double getWebCartHealthMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.web-cart-bomber.health-multiplier", 3.4));
    }

    public double getWebCartDamageMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.web-cart-bomber.damage-multiplier", 1.4));
    }

    public double getWebCartSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.web-cart-bomber.speed-multiplier", 1.24));
    }

    public double getWebCartScale() {
        return Math.max(1.0, Math.min(2.5, cfg().getDouble("mobs.web-cart-bomber.scale", 1.18)));
    }

    public int getWebCartComboCooldownSeconds() {
        return Math.max(3, cfg().getInt("mobs.web-cart-bomber.combo-cooldown-seconds", 8));
    }

    public int getWebCartWebDurationSeconds() {
        return Math.max(2, Math.min(20, cfg().getInt("mobs.web-cart-bomber.web-duration-seconds", 6)));
    }

    public double getWebCartDamage() {
        return Math.max(4.0, Math.min(50.0, cfg().getDouble("mobs.web-cart-bomber.cart-damage", 18.0)));
    }

    public double getWebCartRadius() {
        return Math.max(2.0, Math.min(8.0, cfg().getDouble("mobs.web-cart-bomber.cart-radius", 4.5)));
    }

    // Lightning Drowned
    public double getLightningDrownedHealthMultiplier() {
        return Math.max(1.2, cfg().getDouble("mobs.lightning-drowned.health-multiplier", 3.5));
    }

    public double getLightningDrownedDamageMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.lightning-drowned.damage-multiplier", 1.5));
    }

    public double getLightningDrownedSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.lightning-drowned.speed-multiplier", 1.28));
    }

    public double getLightningDrownedScale() {
        return Math.max(0.8, Math.min(2.0, cfg().getDouble("mobs.lightning-drowned.scale", 1.20)));
    }

    public int getLightningDrownedThrowCooldownSeconds() {
        return Math.max(2, cfg().getInt("mobs.lightning-drowned.throw-cooldown-seconds", 5));
    }

    public double getLightningDrownedStrikeDamage() {
        return Math.max(2.0, cfg().getDouble("mobs.lightning-drowned.strike-damage", 10.0));
    }

    public double getLightningDrownedStrikeRadius() {
        return Math.max(1.5, cfg().getDouble("mobs.lightning-drowned.strike-radius", 3.2));
    }

    // Netherpot Zombie
    public double getNetherpotHealthMultiplier() {
        return Math.max(1.5, cfg().getDouble("mobs.netherpot-zombie.health-multiplier", 4.0));
    }

    public double getNetherpotDamageMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.netherpot-zombie.damage-multiplier", 1.45));
    }

    public double getNetherpotSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.netherpot-zombie.speed-multiplier", 1.30));
    }

    public double getNetherpotScale() {
        return Math.max(0.8, Math.min(2.0, cfg().getDouble("mobs.netherpot-zombie.scale", 1.18)));
    }

    public int getNetherpotMaxPots() {
        return Math.max(0, Math.min(16, cfg().getInt("mobs.netherpot-zombie.max-pots", 6)));
    }

    public int getNetherpotPotCooldownSeconds() {
        return Math.max(2, cfg().getInt("mobs.netherpot-zombie.pot-cooldown-seconds", 4));
    }

    public double getNetherpotHealPercent() {
        return clamp01(cfg().getDouble("mobs.netherpot-zombie.pot-heal-percent", 0.28));
    }

    public int getNetherpotDebuffCooldownSeconds() {
        return Math.max(4, cfg().getInt("mobs.netherpot-zombie.debuff-cooldown-seconds", 10));
    }

    public double getNetherpotPotionDropChance() {
        return clamp01(cfg().getDouble("mobs.netherpot-zombie.potion-drop-chance", 0.35));
    }

    public int getNetherpotPotionDropMin() {
        return Math.max(1, cfg().getInt("mobs.netherpot-zombie.potion-drop-min", 1));
    }

    public int getNetherpotPotionDropMax() {
        return Math.max(getNetherpotPotionDropMin(), cfg().getInt("mobs.netherpot-zombie.potion-drop-max", 2));
    }

    public double getMaceFireworkDropChance() {
        return clamp01(cfg().getDouble("mobs.mace-elytra.firework-drop-chance", 0.35));
    }

    public int getMaceFireworkDropMin() {
        return Math.max(1, cfg().getInt("mobs.mace-elytra.firework-drop-min", 1));
    }

    public int getMaceFireworkDropMax() {
        return Math.max(getMaceFireworkDropMin(), Math.min(64, cfg().getInt("mobs.mace-elytra.firework-drop-max", 3)));
    }

    public int getMaceFireworkFlightPower() {
        return Math.max(1, Math.min(3, cfg().getInt("mobs.mace-elytra.firework-flight-power", 1)));
    }

    // Equipment
    public double getEquipChance() {
        return clamp01(cfg().getDouble("mobs.equipment.equip-chance", 0.90));
    }

    public int getTierWeightIron(boolean mutant) {
        return Math.max(0, cfg().getInt(mutant ? "mobs.equipment.mutant-tier-weights.iron" : "mobs.equipment.tier-weights.iron", mutant ? 15 : 62));
    }

    public int getTierWeightDiamond(boolean mutant) {
        return Math.max(0, cfg().getInt(mutant ? "mobs.equipment.mutant-tier-weights.diamond" : "mobs.equipment.tier-weights.diamond", mutant ? 55 : 30));
    }

    public int getTierWeightNetherite(boolean mutant) {
        return Math.max(0, cfg().getInt(mutant ? "mobs.equipment.mutant-tier-weights.netherite" : "mobs.equipment.tier-weights.netherite", mutant ? 30 : 8));
    }

    public double getEnchantChance() {
        return clamp01(cfg().getDouble("mobs.equipment.enchant-chance", 0.35));
    }

    // Apocalypse AI
    public int getApocalypseTickInterval() {
        return Math.max(2, cfg().getInt("mobs.apocalypse-ai.tick-interval", 5));
    }

    public double getApocalypseTargetRange() {
        return Math.max(12.0, cfg().getDouble("mobs.apocalypse-ai.target-range", 34.0));
    }

    public double getMineSpeedMultiplier() {
        return Math.max(0.25, cfg().getDouble("mobs.apocalypse-ai.mine-speed-multiplier", 1.0));
    }

    public int getMaxBlocksPlacedPerMob() {
        return Math.max(1, cfg().getInt("mobs.apocalypse-ai.max-blocks-placed-per-mob", 24));
    }

    public int getPlaceCooldownTicks() {
        return Math.max(4, cfg().getInt("mobs.apocalypse-ai.place-cooldown-ticks", 16));
    }

    public List<Material> getBuilderBlocks() {
        return builderBlocks;
    }

    // TNT Bomber
    public double getTntHealthMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.tnt-bomber.health-multiplier", 1.5));
    }

    public double getTntSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.tnt-bomber.speed-multiplier", 1.38));
    }

    public double getTntTriggerDistance() {
        return Math.max(1.8, cfg().getDouble("mobs.tnt-bomber.trigger-distance", 3.8));
    }

    public int getTntFuseTicks() {
        return Math.max(10, cfg().getInt("mobs.tnt-bomber.fuse-ticks", 35));
    }

    public double getTntBlockBlastRadius() {
        return Math.max(1.0, cfg().getDouble("mobs.tnt-bomber.block-blast-radius", 3.5));
    }

    public double getTntDamageRadius() {
        return Math.max(2.0, cfg().getDouble("mobs.tnt-bomber.damage-radius", 5.5));
    }

    public double getTntBaseDamage() {
        return Math.max(4.0, cfg().getDouble("mobs.tnt-bomber.base-damage", 26.0));
    }

    public double getTntTrueDamage() {
        return Math.max(0.0, cfg().getDouble("mobs.tnt-bomber.true-damage", 16.0));
    }

    public boolean isTntBreakBlocks() {
        return cfg().getBoolean("mobs.tnt-bomber.break-blocks", false);
    }

    public boolean isTntBypassTotem() {
        return cfg().getBoolean("mobs.tnt-bomber.bypass-totem", true);
    }

    public boolean isTntInstantKillPlayer() {
        return cfg().getBoolean("mobs.tnt-bomber.instant-kill-player", true);
    }

    // Mutants
    public double getMutantHealthMultiplier() {
        return Math.max(1.5, cfg().getDouble("mobs.mutants.health-multiplier", 7.0));
    }

    public double getMutantDamageMultiplier() {
        return Math.max(1.2, cfg().getDouble("mobs.mutants.damage-multiplier", 2.5));
    }

    public double getMutantSpeedMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.mutants.speed-multiplier", 1.24));
    }

    public double getMutantKnockbackResistance() {
        return clamp01(cfg().getDouble("mobs.mutants.knockback-resistance", 0.75));
    }

    public double getMutantStepHeight() {
        return Math.max(0.6, cfg().getDouble("mobs.mutants.step-height", 1.0));
    }

    public double getMutantScale(BloodMobType type) {
        return switch (type) {
            case MUTANT_ZOMBIE -> cfg().getDouble("mobs.mutants.scales.zombie", 1.85);
            case MUTANT_SKELETON -> cfg().getDouble("mobs.mutants.scales.skeleton", 1.75);
            case MUTANT_CREEPER -> cfg().getDouble("mobs.mutants.scales.creeper", 1.70);
            case MUTANT_SPIDER -> cfg().getDouble("mobs.mutants.scales.spider", 1.65);
            case MUTANT_ENDERMAN -> cfg().getDouble("mobs.mutants.scales.enderman", 1.60);
            default -> 1.65;
        };
    }

    public int getMutantCooldownSeconds(String key, int def) {
        return Math.max(2, cfg().getInt("mobs.mutants.ability-cooldown-seconds." + key, def));
    }

    // Titans (Giants)
    public double getTitanHealthMultiplier() {
        return Math.max(2.0, cfg().getDouble("mobs.titans.health-multiplier", 11.5));
    }

    public double getTitanDamageMultiplier() {
        return Math.max(1.5, cfg().getDouble("mobs.titans.damage-multiplier", 3.0));
    }

    public double getTitanSpeedMultiplier() {
        return Math.max(0.9, cfg().getDouble("mobs.titans.speed-multiplier", 1.15));
    }

    public double getTitanKnockbackResistance() {
        return clamp01(cfg().getDouble("mobs.titans.knockback-resistance", 0.90));
    }

    public double getTitanStepHeight() {
        return Math.max(1.0, cfg().getDouble("mobs.titans.step-height", 1.5));
    }

    public double getTitanScale(BloodMobType type) {
        return switch (type) {
            case TITAN_ZOMBIE -> cfg().getDouble("mobs.titans.scales.zombie", 3.00);
            case TITAN_SKELETON -> cfg().getDouble("mobs.titans.scales.skeleton", 2.85);
            case TITAN_CREEPER -> cfg().getDouble("mobs.titans.scales.creeper", 2.75);
            case TITAN_SPIDER -> cfg().getDouble("mobs.titans.scales.spider", 2.65);
            case TITAN_ENDERMAN -> cfg().getDouble("mobs.titans.scales.enderman", 2.55);
            default -> 2.75;
        };
    }

    // Blood Witch Support
    public double getWitchHealthMultiplier() {
        return Math.max(1.0, cfg().getDouble("mobs.blood-witch.health-multiplier", 2.2));
    }

    public double getWitchEscortChance() {
        return clamp01(cfg().getDouble("mobs.blood-witch.escort-chance", 0.35));
    }

    public int getWitchSupportCooldownSeconds() {
        return Math.max(2, cfg().getInt("mobs.blood-witch.support-cooldown-seconds", 5));
    }

    public double getWitchSupportRange() {
        return Math.max(6.0, cfg().getDouble("mobs.blood-witch.support-range", 16.0));
    }

    public double getWitchHealPercent() {
        return clamp01(cfg().getDouble("mobs.blood-witch.heal-percent", 0.22));
    }

    public int getWitchStrengthSeconds() {
        return Math.max(3, cfg().getInt("mobs.blood-witch.strength-seconds", 15));
    }

    public int getWitchInvisibilitySeconds() {
        return Math.max(3, cfg().getInt("mobs.blood-witch.invisibility-seconds", 12));
    }

    // Rewards
    public boolean isRequirePlayerKill() {
        return cfg().getBoolean("rewards.require-player-kill", true);
    }

    public boolean isAllowWolfKills() {
        return cfg().getBoolean("rewards.allow-wolf-kills", false);
    }

    public double getExpMultiplier(BloodMobType type) {
        if (type == null) {
            return 1.0;
        }
        return switch (type) {
            case ENHANCED -> cfg().getDouble("rewards.exp-multipliers.enhanced", 2.0);
            case BREACHER -> cfg().getDouble("rewards.exp-multipliers.breacher", 3.0);
            case BUILDER -> cfg().getDouble("rewards.exp-multipliers.builder", 3.0);
            case TNT_BOMBER -> cfg().getDouble("rewards.exp-multipliers.tnt-bomber", 3.5);
            case MACE_ELYTRA -> cfg().getDouble("rewards.exp-multipliers.mace-elytra", 4.0);
            case SPEAR_DASHER -> cfg().getDouble("rewards.exp-multipliers.spear-dasher", 4.0);
            case WEB_CART_BOMBER -> cfg().getDouble("rewards.exp-multipliers.web-cart-bomber", 4.0);
            case LIGHTNING_DROWNED -> cfg().getDouble("rewards.exp-multipliers.lightning-drowned", 4.5);
            case NETHERPOT_ZOMBIE -> cfg().getDouble("rewards.exp-multipliers.netherpot-zombie", 4.5);
            case BLOOD_WITCH -> cfg().getDouble("rewards.exp-multipliers.blood-witch", 3.5);
            case MUTANT_ZOMBIE, MUTANT_SKELETON, MUTANT_CREEPER, MUTANT_SPIDER, MUTANT_ENDERMAN ->
                    cfg().getDouble("rewards.exp-multipliers.mutant", 5.0);
            case TITAN_ZOMBIE, TITAN_SKELETON, TITAN_CREEPER, TITAN_SPIDER, TITAN_ENDERMAN ->
                    cfg().getDouble("rewards.exp-multipliers.titan", 7.0);
        };
    }

    public boolean isPerKillMoneyEnabled() {
        return cfg().getBoolean("rewards.per-kill-money.enabled", true);
    }

    public double getPerKillMoney(BloodMobType type) {
        if (type == null || type == BloodMobType.ENHANCED) {
            return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.normal", 1000.0));
        }
        if (type.isTitan()) {
            return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.titan", 5000.0));
        }
        if (type.isMutant()) {
            return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.mutant", 5000.0));
        }
        return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.special", 5000.0));
    }

    public double getNormalKillMoney() {
        return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.normal", 1000.0));
    }

    public double getMutantKillMoney() {
        return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.mutant", 5000.0));
    }

    public boolean isKillMilestoneEnabled() {
        return cfg().getBoolean("rewards.kill-milestone.enabled", false);
    }

    public int getKillsRequiredForReward() {
        return cachedKillsRequired;
    }

    public double getKillMilestoneMoney() {
        return Math.max(0.0, cfg().getDouble("rewards.kill-milestone.money-reward", 2000.0));
    }

    public double getDailyMoneyCapUtc7() {
        if (cfg().contains("rewards.per-kill-money.daily-money-cap-utc7")) {
            return Math.max(0.0, cfg().getDouble("rewards.per-kill-money.daily-money-cap-utc7", 500000.0));
        }
        return Math.max(0.0, cfg().getDouble("rewards.kill-milestone.daily-money-cap-utc7", 500000.0));
    }

    public boolean isEquipmentDropEnabled() {
        return cfg().getBoolean("rewards.equipment-drop.enabled", true);
    }

    public double getEquipmentDropChance(boolean mutant) {
        return clamp01(cfg().getDouble(
                mutant ? "rewards.equipment-drop.mutant-chance" : "rewards.equipment-drop.normal-chance",
                mutant ? 0.14 : 0.03
        ));
    }

    public double getEquipmentMinDurabilityRatio() {
        return clamp01(cfg().getDouble("rewards.equipment-drop.min-durability-ratio", 0.35));
    }

    public double getEquipmentMaxDurabilityRatio() {
        return Math.max(getEquipmentMinDurabilityRatio(),
                clamp01(cfg().getDouble("rewards.equipment-drop.max-durability-ratio", 0.80)));
    }

    public boolean isRareDropEnabled() {
        return cfg().getBoolean("rewards.rare-drop.enabled", true);
    }

    public double getRareDropChance(boolean mutant) {
        return clamp01(cfg().getDouble(
                mutant ? "rewards.rare-drop.mutant-chance" : "rewards.rare-drop.normal-chance",
                mutant ? 0.12 : 0.015
        ));
    }

    public List<RareDropEntry> getRareDropPool() {
        return rareDropPool;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
