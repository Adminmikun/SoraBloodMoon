package vn.soramc.bloodmoon.mob;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Boss;
import org.bukkit.entity.ElderGuardian;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.PigZombie;
import org.bukkit.entity.Ravager;
import org.bukkit.entity.Warden;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.config.MessageManager;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Factory and PDC tagger for Blood Moon enhanced mobs, Mutants, Tool Breachers/Builders, and TNT Bombers.
 * Protects EliteMobs, Bosses (Wither/Warden/ElderGuardian), neutral Piglins, cured ZombieVillagers,
 * and nametagged Iron Farm / Villager Trading Hall zombies.
 */
public final class BloodMobFactory {

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final MessageManager messages;
    private final GearLoadoutService gearService;

    private final NamespacedKey keyBloodMoon;
    private final NamespacedKey keyMobType;
    private final NamespacedKey keyNightId;
    private final NamespacedKey keyGearTier;
    private final NamespacedKey keyPlacedBlocks;

    public BloodMobFactory(SoraBloodMoonPlugin plugin, ConfigManager config, MessageManager messages) {
        this.plugin = plugin;
        this.config = config;
        this.messages = messages;
        this.gearService = new GearLoadoutService(plugin, config);
        this.keyBloodMoon = new NamespacedKey(plugin, "bloodmoon_mob");
        this.keyMobType = new NamespacedKey(plugin, "bloodmoon_type");
        this.keyNightId = new NamespacedKey(plugin, "bloodmoon_night_id");
        this.keyGearTier = new NamespacedKey(plugin, "bloodmoon_gear_tier");
        this.keyPlacedBlocks = new NamespacedKey(plugin, "placed_blocks");
    }

    public GearLoadoutService getGearService() {
        return gearService;
    }

    public boolean isBloodMoonMob(Entity entity) {
        if (!(entity instanceof LivingEntity living)) {
            return false;
        }
        return living.getPersistentDataContainer().has(keyBloodMoon, PersistentDataType.BYTE);
    }

    public BloodMobType getMobType(Entity entity) {
        if (!(entity instanceof LivingEntity living)) {
            return null;
        }
        String raw = living.getPersistentDataContainer().get(keyMobType, PersistentDataType.STRING);
        return BloodMobType.fromString(raw);
    }

    public GearLoadoutService.GearTier getGearTier(Entity entity) {
        if (!(entity instanceof LivingEntity living)) {
            return GearLoadoutService.GearTier.IRON;
        }
        String raw = living.getPersistentDataContainer().get(keyGearTier, PersistentDataType.STRING);
        if (raw == null) {
            return GearLoadoutService.GearTier.IRON;
        }
        try {
            return GearLoadoutService.GearTier.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return GearLoadoutService.GearTier.IRON;
        }
    }

    public int getPlacedBlocksCount(LivingEntity entity) {
        Integer count = entity.getPersistentDataContainer().get(keyPlacedBlocks, PersistentDataType.INTEGER);
        return count == null ? 0 : count;
    }

    public int incrementPlacedBlocksCount(LivingEntity entity) {
        int next = getPlacedBlocksCount(entity) + 1;
        entity.getPersistentDataContainer().set(keyPlacedBlocks, PersistentDataType.INTEGER, next);
        return next;
    }

    /**
     * Strict filter preventing corruption of EliteMobs, Bosses, Wardens, cured Zombie Villagers,
     * neutral Zombified Piglins, and nametagged Iron Farm / Villager Trading Hall zombies.
     */
    public boolean isEligibleForEnhancement(Monster monster) {
        if (monster == null || !monster.isValid() || monster.isDead()) {
            return false;
        }
        if (isBloodMoonMob(monster)) {
            return false;
        }
        if (monster instanceof Boss
                || monster instanceof Warden
                || monster instanceof ElderGuardian
                || monster instanceof Ravager
                || monster instanceof ZombieVillager
                || monster instanceof PigZombie) {
            return false;
        }
        // Protect nametagged & persistent zombies (Iron Farms, Trading Halls, custom pet mobs)
        if (monster.customName() != null || !monster.getRemoveWhenFarAway()) {
            return false;
        }
        // Protect known custom-mob/NPC plugin entities (EliteMobs, MythicMobs, Citizens, SoraPet, etc.)
        // without blindly rejecting harmless metadata PDC keys from utility/season/anti-lag plugins!
        Set<NamespacedKey> keys = monster.getPersistentDataContainer().getKeys();
        if (hasBlockedPdcNamespace(keys, config.getIgnoredPdcNamespaces())) {
            if (config.isDebugLogging()) {
                plugin.getLogger().info("[Debug] Skipped mob " + monster.getType() + " due to ignored PDC namespace: " + keys);
            }
            return false;
        }
        return true;
    }

    /**
     * Enhances an eligible natural/spawner Monster during Blood Moon.
     */
    public static boolean hasBlockedPdcNamespace(Collection<NamespacedKey> keys, Set<String> ignoredNamespaces) {
        if (keys == null || keys.isEmpty() || ignoredNamespaces == null || ignoredNamespaces.isEmpty()) {
            return false;
        }
        for (NamespacedKey key : keys) {
            if (key != null && ignoredNamespaces.contains(key.getNamespace().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    public BloodMobType enhanceExistingMob(Monster monster, long nightId) {
        if (!isEligibleForEnhancement(monster)) {
            return getMobType(monster);
        }
        BloodMobType rolled = rollArchetypeFor(monster.getType());
        applyArchetype(monster, rolled, nightId, false);
        return rolled;
    }

    /**
     * Directly enhances a Monster spawned by SoraBloodMoon's own wave spawner,
     * bypassing foreign PDC checks in case utility plugins tagged it during CreatureSpawnEvent.
     */
    public BloodMobType enhanceWaveMob(Monster monster, long nightId) {
        if (monster == null || !monster.isValid() || monster.isDead() || isBloodMoonMob(monster)) {
            return getMobType(monster);
        }
        BloodMobType rolled = rollArchetypeFor(monster.getType());
        applyArchetype(monster, rolled, nightId, false);
        return rolled;
    }

    /**
     * Spawns a specific Blood Moon mob archetype at the given location (used by /bm spawn).
     */
    public LivingEntity spawnSpecificMob(Location loc, BloodMobType type, long nightId) {
        if (loc == null || loc.getWorld() == null || type == null) {
            return null;
        }
        Entity entity = loc.getWorld().spawnEntity(loc, type.getDefaultEntityType());
        if (!(entity instanceof LivingEntity living)) {
            entity.remove();
            return null;
        }
        applyArchetype(living, type, nightId, true);
        return living;
    }

    private BloodMobType rollArchetypeFor(EntityType entityType) {
        double roll = ThreadLocalRandom.current().nextDouble();
        double mutantChance = config.getMutantChance();

        if (isZombieLike(entityType)) {
            double cMutant = mutantChance;
            double cTnt = cMutant + config.getTntBomberChance();
            double cBreacher = cTnt + config.getBreacherChance();
            double cBuilder = cBreacher + config.getBuilderChance();

            if (roll < cMutant) return BloodMobType.MUTANT_ZOMBIE;
            if (roll < cTnt) return BloodMobType.TNT_BOMBER;
            if (roll < cBreacher) return BloodMobType.BREACHER;
            if (roll < cBuilder) return BloodMobType.BUILDER;
            return BloodMobType.ENHANCED;
        }
        if (isSkeletonLike(entityType)) {
            return roll < mutantChance ? BloodMobType.MUTANT_SKELETON : BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.CREEPER) {
            return roll < mutantChance ? BloodMobType.MUTANT_CREEPER : BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.SPIDER || entityType == EntityType.CAVE_SPIDER) {
            return roll < mutantChance ? BloodMobType.MUTANT_SPIDER : BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.ENDERMAN) {
            return roll < mutantChance ? BloodMobType.MUTANT_ENDERMAN : BloodMobType.ENHANCED;
        }
        return BloodMobType.ENHANCED;
    }

    public void applyArchetype(LivingEntity entity, BloodMobType type, long nightId, boolean adminSpawned) {
        // CRITICAL anti-dupe: prevent Blood Moon mobs from picking up player-dropped god gear
        entity.setCanPickupItems(false);

        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        pdc.set(keyBloodMoon, PersistentDataType.BYTE, (byte) 1);
        pdc.set(keyMobType, PersistentDataType.STRING, type.name());
        pdc.set(keyNightId, PersistentDataType.LONG, nightId);

        double hpMult;
        double dmgMult;
        double spdMult;
        double kbRes;

        if (type.isMutant()) {
            hpMult = config.getMutantHealthMultiplier();
            dmgMult = config.getMutantDamageMultiplier();
            spdMult = config.getMutantSpeedMultiplier();
            kbRes = config.getMutantKnockbackResistance();
            setAttributeBase(entity, Attribute.SCALE, config.getMutantScale(type));
            setAttributeBase(entity, Attribute.STEP_HEIGHT, config.getMutantStepHeight());
        } else if (type == BloodMobType.TNT_BOMBER) {
            hpMult = config.getTntHealthMultiplier();
            dmgMult = config.getBaseDamageMultiplier();
            spdMult = config.getTntSpeedMultiplier();
            kbRes = config.getBaseKnockbackResistance();
        } else if (type == BloodMobType.BREACHER || type == BloodMobType.BUILDER) {
            hpMult = config.getBaseHealthMultiplier() * 1.2;
            dmgMult = config.getBaseDamageMultiplier() * 1.1;
            spdMult = config.getBaseSpeedMultiplier() * 1.05;
            kbRes = Math.min(0.6, config.getBaseKnockbackResistance() + 0.15);
            setAttributeBase(entity, Attribute.STEP_HEIGHT, 1.0);
        } else {
            hpMult = config.getBaseHealthMultiplier();
            dmgMult = config.getBaseDamageMultiplier();
            spdMult = config.getBaseSpeedMultiplier();
            kbRes = config.getBaseKnockbackResistance();
        }

        multiplyAttribute(entity, Attribute.MAX_HEALTH, hpMult, 1024.0);
        AttributeInstance maxHp = entity.getAttribute(Attribute.MAX_HEALTH);
        if (maxHp != null) {
            entity.setHealth(maxHp.getValue());
        }
        multiplyAttribute(entity, Attribute.ATTACK_DAMAGE, dmgMult, 120.0);
        multiplyAttribute(entity, Attribute.MOVEMENT_SPEED, spdMult, 0.55);
        setAttributeBase(entity, Attribute.FOLLOW_RANGE, config.getBaseFollowRange());
        setAttributeBase(entity, Attribute.KNOCKBACK_RESISTANCE, kbRes);

        GearLoadoutService.GearTier tier = gearService.equipMob(entity, type);
        if (tier != null) {
            pdc.set(keyGearTier, PersistentDataType.STRING, tier.name());
        }

        if (adminSpawned) {
            if (entity instanceof Zombie z) {
                z.setShouldBurnInDay(false);
            } else if (entity instanceof AbstractSkeleton s) {
                s.setShouldBurnInDay(false);
            }
        }

        entity.customName(messages.parse(type.getMiniMessageName()));
        entity.setCustomNameVisible(type.isMutant() || type == BloodMobType.TNT_BOMBER);
    }

    private void multiplyAttribute(LivingEntity entity, Attribute attribute, double multiplier, double cap) {
        AttributeInstance inst = entity.getAttribute(attribute);
        if (inst != null) {
            double next = Math.min(cap, inst.getBaseValue() * multiplier);
            inst.setBaseValue(next);
        }
    }

    private void setAttributeBase(LivingEntity entity, Attribute attribute, double value) {
        AttributeInstance inst = entity.getAttribute(attribute);
        if (inst != null) {
            inst.setBaseValue(value);
        }
    }

    private boolean isZombieLike(EntityType type) {
        return type == EntityType.ZOMBIE
                || type == EntityType.HUSK
                || type == EntityType.DROWNED;
    }

    private boolean isSkeletonLike(EntityType type) {
        return type == EntityType.SKELETON
                || type == EntityType.STRAY
                || type == EntityType.BOGGED
                || type == EntityType.WITHER_SKELETON;
    }
}
