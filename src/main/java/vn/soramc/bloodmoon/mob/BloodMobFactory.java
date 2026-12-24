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
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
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
    private final NamespacedKey keyTotems;
    private final NamespacedKey keySupportPotion;
    private final NamespacedKey keyTempWebCart;
    private final NamespacedKey keyEndPurged;
    private final NamespacedKey keyAdminTest;
    private final NamespacedKey keyLightningTrident;
    private final NamespacedKey keyNetherpotPots;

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
        this.keyTotems = new NamespacedKey(plugin, "bloodmoon_totems");
        this.keySupportPotion = new NamespacedKey(plugin, "bloodmoon_support_potion");
        this.keyTempWebCart = new NamespacedKey(plugin, "bloodmoon_temp_cart");
        this.keyEndPurged = new NamespacedKey(plugin, "bloodmoon_end_purged");
        this.keyAdminTest = new NamespacedKey(plugin, "bloodmoon_admin_test");
        this.keyLightningTrident = new NamespacedKey(plugin, "bloodmoon_lightning_trident");
        this.keyNetherpotPots = new NamespacedKey(plugin, "bloodmoon_netherpot_pots");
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

    public int getRemainingTotems(LivingEntity entity) {
        if (entity == null) {
            return 0;
        }
        Integer count = entity.getPersistentDataContainer().get(keyTotems, PersistentDataType.INTEGER);
        return count == null ? 0 : Math.max(0, count);
    }

    public int decrementTotems(LivingEntity entity) {
        int left = Math.max(0, getRemainingTotems(entity) - 1);
        if (left > 0) {
            entity.getPersistentDataContainer().set(keyTotems, PersistentDataType.INTEGER, left);
        } else {
            entity.getPersistentDataContainer().remove(keyTotems);
        }
        return left;
    }

    public void clearTotems(LivingEntity entity) {
        if (entity != null) {
            entity.getPersistentDataContainer().remove(keyTotems);
        }
    }

    public void markEndPurged(LivingEntity entity) {
        if (entity != null) {
            entity.getPersistentDataContainer().set(keyEndPurged, PersistentDataType.BYTE, (byte) 1);
        }
    }

    public boolean isEndPurged(Entity entity) {
        return entity instanceof LivingEntity living
                && living.getPersistentDataContainer().has(keyEndPurged, PersistentDataType.BYTE);
    }

    public void markAdminTestSpawn(LivingEntity entity) {
        if (entity != null) {
            entity.getPersistentDataContainer().set(keyAdminTest, PersistentDataType.BYTE, (byte) 1);
        }
    }

    public boolean isAdminTestSpawn(Entity entity) {
        return entity instanceof LivingEntity living
                && living.getPersistentDataContainer().has(keyAdminTest, PersistentDataType.BYTE);
    }

    public void tagLightningTrident(Entity entity) {
        if (entity != null) {
            entity.getPersistentDataContainer().set(keyLightningTrident, PersistentDataType.BYTE, (byte) 1);
        }
    }

    public boolean isLightningTrident(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(keyLightningTrident, PersistentDataType.BYTE);
    }

    public int getRemainingNetherpots(LivingEntity entity) {
        if (entity == null) {
            return 0;
        }
        Integer count = entity.getPersistentDataContainer().get(keyNetherpotPots, PersistentDataType.INTEGER);
        return count == null ? 0 : Math.max(0, count);
    }

    public int decrementNetherpots(LivingEntity entity) {
        int left = Math.max(0, getRemainingNetherpots(entity) - 1);
        if (left > 0) {
            entity.getPersistentDataContainer().set(keyNetherpotPots, PersistentDataType.INTEGER, left);
        } else {
            entity.getPersistentDataContainer().remove(keyNetherpotPots);
        }
        return left;
    }

    public void tagTempWebCart(Entity entity) {
        if (entity != null) {
            entity.getPersistentDataContainer().set(keyTempWebCart, PersistentDataType.BYTE, (byte) 1);
        }
    }

    public boolean isTempWebCart(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(keyTempWebCart, PersistentDataType.BYTE);
    }

    public void tagSupportPotion(Entity projectile, String kind) {
        if (projectile != null && kind != null) {
            projectile.getPersistentDataContainer().set(keySupportPotion, PersistentDataType.STRING, kind);
        }
    }

    public String getSupportPotionKind(Entity projectile) {
        if (projectile == null) {
            return null;
        }
        return projectile.getPersistentDataContainer().get(keySupportPotion, PersistentDataType.STRING);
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
        double titanChance = config.getTitanChance();
        double mutantChance = config.getMutantChance();

        if (entityType == EntityType.WITCH) {
            return BloodMobType.BLOOD_WITCH;
        }
        if (entityType == EntityType.DROWNED) {
            double lightningChance = Math.min(0.55, config.getLightningDrownedChance() * 5.0);
            if (roll < lightningChance) {
                return BloodMobType.LIGHTNING_DROWNED;
            }
        }
        if (isZombieLike(entityType)) {
            double cTitan = titanChance;
            double cMutant = cTitan + mutantChance;
            double cMace = cMutant + config.getMaceElytraChance();
            double cSpear = cMace + config.getSpearDasherChance();
            double cWebCart = cSpear + config.getWebCartBomberChance();
            double cNetherpot = cWebCart + config.getNetherpotZombieChance();
            double cTnt = cNetherpot + config.getTntBomberChance();
            double cBreacher = cTnt + config.getBreacherChance();
            double cBuilder = cBreacher + config.getBuilderChance();

            if (roll < cTitan) return BloodMobType.TITAN_ZOMBIE;
            if (roll < cMutant) return BloodMobType.MUTANT_ZOMBIE;
            if (roll < cMace) return BloodMobType.MACE_ELYTRA;
            if (roll < cSpear) return BloodMobType.SPEAR_DASHER;
            if (roll < cWebCart) return BloodMobType.WEB_CART_BOMBER;
            if (roll < cNetherpot) return BloodMobType.NETHERPOT_ZOMBIE;
            if (roll < cTnt) return BloodMobType.TNT_BOMBER;
            if (roll < cBreacher) return BloodMobType.BREACHER;
            if (roll < cBuilder) return BloodMobType.BUILDER;
            return BloodMobType.ENHANCED;
        }
        if (isSkeletonLike(entityType)) {
            double cTitan = titanChance;
            double cMutant = cTitan + mutantChance;
            double cSpear = cMutant + config.getSpearDasherChance() * 0.6;
            if (roll < cTitan) return BloodMobType.TITAN_SKELETON;
            if (roll < cMutant) return BloodMobType.MUTANT_SKELETON;
            if (roll < cSpear) return BloodMobType.SPEAR_DASHER;
            return BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.PILLAGER || entityType == EntityType.VINDICATOR) {
            if (roll < config.getSpearDasherChance() * 1.5) return BloodMobType.SPEAR_DASHER;
            if (roll < (config.getSpearDasherChance() + config.getWebCartBomberChance()) * 1.5) return BloodMobType.WEB_CART_BOMBER;
            return BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.CREEPER) {
            if (roll < titanChance) return BloodMobType.TITAN_CREEPER;
            if (roll < titanChance + mutantChance) return BloodMobType.MUTANT_CREEPER;
            return BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.SPIDER || entityType == EntityType.CAVE_SPIDER) {
            if (roll < titanChance) return BloodMobType.TITAN_SPIDER;
            if (roll < titanChance + mutantChance) return BloodMobType.MUTANT_SPIDER;
            return BloodMobType.ENHANCED;
        }
        if (entityType == EntityType.ENDERMAN) {
            if (roll < titanChance) return BloodMobType.TITAN_ENDERMAN;
            if (roll < titanChance + mutantChance) return BloodMobType.MUTANT_ENDERMAN;
            return BloodMobType.ENHANCED;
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

        if (type.isTitan()) {
            hpMult = config.getTitanHealthMultiplier();
            dmgMult = config.getTitanDamageMultiplier();
            spdMult = config.getTitanSpeedMultiplier();
            kbRes = config.getTitanKnockbackResistance();
            setAttributeBase(entity, Attribute.SCALE, config.getTitanScale(type));
            setAttributeBase(entity, Attribute.STEP_HEIGHT, config.getTitanStepHeight());
        } else if (type.isMutant()) {
            hpMult = config.getMutantHealthMultiplier();
            dmgMult = config.getMutantDamageMultiplier();
            spdMult = config.getMutantSpeedMultiplier();
            kbRes = config.getMutantKnockbackResistance();
            setAttributeBase(entity, Attribute.SCALE, config.getMutantScale(type));
            setAttributeBase(entity, Attribute.STEP_HEIGHT, config.getMutantStepHeight());
        } else if (type == BloodMobType.MACE_ELYTRA) {
            hpMult = config.getMaceHealthMultiplier();
            dmgMult = config.getMaceDamageMultiplier();
            spdMult = config.getMaceSpeedMultiplier();
            kbRes = Math.min(0.65, config.getBaseKnockbackResistance() + 0.25);
            setAttributeBase(entity, Attribute.SCALE, config.getMaceScale());
            setAttributeBase(entity, Attribute.STEP_HEIGHT, 1.0);
        } else if (type == BloodMobType.SPEAR_DASHER) {
            hpMult = config.getSpearHealthMultiplier();
            dmgMult = config.getSpearDamageMultiplier();
            spdMult = config.getSpearSpeedMultiplier();
            kbRes = Math.min(0.65, config.getBaseKnockbackResistance() + 0.20);
            setAttributeBase(entity, Attribute.SCALE, config.getSpearScale());
            setAttributeBase(entity, Attribute.STEP_HEIGHT, 1.0);
        } else if (type == BloodMobType.WEB_CART_BOMBER) {
            hpMult = config.getWebCartHealthMultiplier();
            dmgMult = config.getWebCartDamageMultiplier();
            spdMult = config.getWebCartSpeedMultiplier();
            kbRes = Math.min(0.60, config.getBaseKnockbackResistance() + 0.15);
            setAttributeBase(entity, Attribute.SCALE, config.getWebCartScale());
            setAttributeBase(entity, Attribute.STEP_HEIGHT, 1.0);
        } else if (type == BloodMobType.LIGHTNING_DROWNED) {
            hpMult = config.getLightningDrownedHealthMultiplier();
            dmgMult = config.getLightningDrownedDamageMultiplier();
            spdMult = config.getLightningDrownedSpeedMultiplier();
            kbRes = Math.min(0.65, config.getBaseKnockbackResistance() + 0.20);
            setAttributeBase(entity, Attribute.SCALE, config.getLightningDrownedScale());
            setAttributeBase(entity, Attribute.STEP_HEIGHT, 1.0);
        } else if (type == BloodMobType.NETHERPOT_ZOMBIE) {
            hpMult = config.getNetherpotHealthMultiplier();
            dmgMult = config.getNetherpotDamageMultiplier();
            spdMult = config.getNetherpotSpeedMultiplier();
            kbRes = Math.min(0.85, config.getBaseKnockbackResistance() + 0.45);
            setAttributeBase(entity, Attribute.SCALE, config.getNetherpotScale());
            setAttributeBase(entity, Attribute.STEP_HEIGHT, 1.0);
            int pots = config.getNetherpotMaxPots();
            if (pots > 0) {
                pdc.set(keyNetherpotPots, PersistentDataType.INTEGER, pots);
            }
            entity.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 600, 1, true, true));
            entity.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 600, 1, true, true));
            entity.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 600, 0, true, false));
        } else if (type == BloodMobType.BLOOD_WITCH) {
            hpMult = config.getWitchHealthMultiplier();
            dmgMult = config.getBaseDamageMultiplier();
            spdMult = config.getBaseSpeedMultiplier() * 1.08;
            kbRes = config.getBaseKnockbackResistance();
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
            double minSc = config.getBaseMinScale();
            double maxSc = config.getBaseMaxScale();
            double sc = minSc >= maxSc ? minSc : ThreadLocalRandom.current().nextDouble(minSc, maxSc);
            setAttributeBase(entity, Attribute.SCALE, sc);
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

        // Roll 1-5 Totems of Undying for eligible Blood Moon mobs (never TNT_BOMBER)
        int rolledTotems = rollTotemCount(type);
        if (rolledTotems > 0) {
            pdc.set(keyTotems, PersistentDataType.INTEGER, rolledTotems);
            gearService.equipTotemVisualIfFree(entity);
        }

        entity.customName(messages.parse(type.getMiniMessageName()));
        entity.setCustomNameVisible(type.isBossTier()
                || type == BloodMobType.TNT_BOMBER
                || type == BloodMobType.MACE_ELYTRA
                || type == BloodMobType.SPEAR_DASHER
                || type == BloodMobType.WEB_CART_BOMBER
                || type == BloodMobType.LIGHTNING_DROWNED
                || type == BloodMobType.NETHERPOT_ZOMBIE
                || type == BloodMobType.BLOOD_WITCH);

        // Spawn a Support Witch escort alongside Mutants/Titants when naturally spawned
        if (!adminSpawned && type.isBossTier() && config.getWitchEscortChance() > 0.0
                && ThreadLocalRandom.current().nextDouble() < config.getWitchEscortChance()) {
            spawnEscortWitchNear(entity.getLocation(), nightId);
        }
    }

    public int rollTotemCount(BloodMobType type) {
        if (!config.isMobTotemsEnabled() || type == null || type == BloodMobType.TNT_BOMBER) {
            return 0;
        }
        double chance = type.isTitan()
                ? config.getMobTotemTitanChance()
                : (type.isMutant() || type == BloodMobType.MACE_ELYTRA
                || type == BloodMobType.NETHERPOT_ZOMBIE || type == BloodMobType.LIGHTNING_DROWNED
                ? config.getMobTotemMutantChance()
                : config.getMobTotemNormalChance());
        if (ThreadLocalRandom.current().nextDouble() >= chance) {
            return 0;
        }
        int min = config.getMobTotemMin();
        int max = config.getMobTotemMax();
        return min >= max ? min : ThreadLocalRandom.current().nextInt(min, max + 1);
    }

    private void spawnEscortWitchNear(Location origin, long nightId) {
        if (origin == null || origin.getWorld() == null) {
            return;
        }
        Location loc = origin.clone().add(
                ThreadLocalRandom.current().nextDouble(-2.5, 2.5),
                0.0,
                ThreadLocalRandom.current().nextDouble(-2.5, 2.5)
        );
        if (!origin.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
            return;
        }
        boolean feetPassable = loc.getBlock().isPassable();
        boolean headPassable = loc.clone().add(0, 1, 0).getBlock().isPassable();
        Location spawnLoc = (feetPassable && headPassable) ? loc : origin;
        Entity ent = origin.getWorld().spawnEntity(spawnLoc, EntityType.WITCH);
        if (ent instanceof LivingEntity witch && witch.isValid() && !witch.isDead()) {
            applyArchetype(witch, BloodMobType.BLOOD_WITCH, nightId, true);
        }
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
