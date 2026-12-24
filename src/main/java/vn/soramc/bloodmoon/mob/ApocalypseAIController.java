package vn.soramc.bloodmoon.mob;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.farm.MobFarmDetector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Zombie Apocalypse AI controller:
 * - Feeds genuinely trapped mob samples into MobFarmDetector.
 * - Breachers mine through mob farm walls/slabs/trapdoors/glass using Pickaxe & Shovel with live crack progress.
 * - Builders pillar up & bridge across water/gaps with persistent blocks (PDC-tracked per-mob cap).
 * - TNT Suicide Bombers rush players, hiss for fuseTicks, blast mob farm blocks (never Spawners / never normal claims),
 *   and detonate using Paper 26.2 DamageType.EXPLOSION with true armor-piercing damage & Totem of Undying bypass.
 */
public final class ApocalypseAIController {

    private static final class MiningState {
        Location blockLoc;
        float progress;
        int sourceId;
    }

    private static final class MovementSample {
        double x, y, z;
        int stuckTicks;
    }

    private static final class MaceState {
        boolean diving;
        double peakY;
        long nextLaunchMillis;
        int airTicks;
    }

    private static final class SpearState {
        int phase; // 0 = idle/ready, 1 = forward lunge dash, 2 = zig-zag strafe dash
        int phaseTicks;
        int strafeSign = 1;
        boolean hitThisDash;
        long nextDashMillis;
    }

    private record TempCobweb(World world, int x, int y, int z, long expireMillis) {}

    private static final class ActiveWebCart {
        final Entity cart;
        final UUID ownerMobId;
        int ticksLeft;

        ActiveWebCart(Entity cart, UUID ownerMobId, int ticksLeft) {
            this.cart = cart;
            this.ownerMobId = ownerMobId;
            this.ticksLeft = ticksLeft;
        }
    }

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final BloodMobFactory factory;
    private final MobFarmDetector farmDetector;
    private final TotemBypassManager totemBypass;

    private final Map<UUID, MiningState> miningStates = new HashMap<>();
    private final Map<UUID, MovementSample> movementSamples = new HashMap<>();
    private final Map<UUID, Long> placeCooldownUntil = new HashMap<>();
    private final Map<UUID, Integer> tntFuseRemaining = new HashMap<>();
    private final Map<UUID, MaceState> maceStates = new HashMap<>();
    private final Map<UUID, SpearState> spearStates = new HashMap<>();
    private final Map<UUID, Long> webCartCooldownUntil = new HashMap<>();
    private final Map<UUID, Long> lightningTridentCooldownUntil = new HashMap<>();
    private final Map<UUID, Long> netherpotPotCooldownUntil = new HashMap<>();
    private final Map<UUID, Long> netherpotDebuffCooldownUntil = new HashMap<>();
    private final Map<UUID, Long> netherpotBuffCooldownUntil = new HashMap<>();
    private final List<TempCobweb> tempCobwebs = new ArrayList<>();
    private final List<ActiveWebCart> activeWebCarts = new ArrayList<>();

    private BukkitTask aiTask;
    private long tickCounter = 0L;

    public ApocalypseAIController(SoraBloodMoonPlugin plugin, ConfigManager config, BloodMobFactory factory,
                                  MobFarmDetector farmDetector, TotemBypassManager totemBypass) {
        this.plugin = plugin;
        this.config = config;
        this.factory = factory;
        this.farmDetector = farmDetector;
        this.totemBypass = totemBypass;
    }

    public void start() {
        stop();
        int interval = config.getApocalypseTickInterval();
        this.aiTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(interval), interval, interval);
    }

    public void stop() {
        if (aiTask != null) {
            aiTask.cancel();
            aiTask = null;
        }
        for (MiningState st : miningStates.values()) {
            clearBlockDamage(st);
        }
        miningStates.clear();
        movementSamples.clear();
        placeCooldownUntil.clear();
        tntFuseRemaining.clear();
        maceStates.clear();
        spearStates.clear();
        webCartCooldownUntil.clear();
        lightningTridentCooldownUntil.clear();
        netherpotPotCooldownUntil.clear();
        netherpotDebuffCooldownUntil.clear();
        netherpotBuffCooldownUntil.clear();
        for (TempCobweb web : tempCobwebs) {
            clearTempCobweb(web);
        }
        tempCobwebs.clear();
        for (ActiveWebCart ac : activeWebCarts) {
            if (ac.cart != null && ac.cart.isValid()) {
                ac.cart.remove();
            }
        }
        activeWebCarts.clear();
    }

    /**
     * Clears active mining cracks, temporary cobwebs, active TNT minecarts, and AI combat states
     * in a world immediately when Blood Moon ends.
     */
    public void clearWorldState(World world) {
        if (world == null) {
            return;
        }
        UUID worldId = world.getUID();
        miningStates.entrySet().removeIf(entry -> {
            MiningState st = entry.getValue();
            if (st.blockLoc != null && st.blockLoc.getWorld() != null && st.blockLoc.getWorld().getUID().equals(worldId)) {
                clearBlockDamage(st);
                return true;
            }
            return false;
        });
        tempCobwebs.removeIf(web -> web.world() != null && web.world().getUID().equals(worldId) && clearTempCobweb(web));
        activeWebCarts.removeIf(ac -> {
            if (ac.cart == null || !ac.cart.isValid()) {
                return true;
            }
            if (ac.cart.getWorld().getUID().equals(worldId)) {
                ac.cart.remove();
                return true;
            }
            return false;
        });
        for (Entity entity : world.getEntitiesByClass(Monster.class)) {
            UUID id = entity.getUniqueId();
            movementSamples.remove(id);
            placeCooldownUntil.remove(id);
            tntFuseRemaining.remove(id);
            maceStates.remove(id);
            spearStates.remove(id);
            webCartCooldownUntil.remove(id);
            lightningTridentCooldownUntil.remove(id);
            netherpotPotCooldownUntil.remove(id);
            netherpotDebuffCooldownUntil.remove(id);
            netherpotBuffCooldownUntil.remove(id);
        }
    }

    private void tick(int stepTicks) {
        tickCounter += stepTicks;
        tickTempCobwebsAndCarts(stepTicks);
        Set<UUID> seenAlive = new HashSet<>();
        double targetRange = config.getApocalypseTargetRange();
        double targetRangeSq = targetRange * targetRange;

        for (World world : Bukkit.getWorlds()) {
            if (!config.isWorldAllowed(world.getName())) {
                continue;
            }
            List<Player> survivalPlayers = world.getPlayers().stream()
                    .filter(p -> p.isValid() && !p.isDead()
                            && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE))
                    .toList();
            if (survivalPlayers.isEmpty()) {
                continue;
            }

            boolean bloodMoonActive = plugin.getBloodMoonManager().isBloodMoonActive(world);
            for (Entity entity : world.getEntitiesByClass(Monster.class)) {
                if (!(entity instanceof Monster mob) || !mob.isValid() || mob.isDead()) {
                    continue;
                }
                if (!factory.isBloodMoonMob(mob)) {
                    continue;
                }
                BloodMobType mobType = factory.getMobType(mob);
                if (mobType == null) {
                    continue;
                }
                if (!bloodMoonActive && !factory.isAdminTestSpawn(mob)) {
                    if (config.isDespawnSpecialMobsOnEnd()) {
                        plugin.getBloodMoonManager().killRemainingBloodMoonMob(mob);
                    } else if (mob.getTarget() instanceof Player) {
                        mob.setTarget(null);
                    }
                    continue;
                }

                UUID mobId = mob.getUniqueId();
                seenAlive.add(mobId);

                Player target = resolveTargetPlayer(mob, survivalPlayers, targetRangeSq);
                if (target == null) {
                    resetMining(mobId);
                    if (mobType == BloodMobType.MACE_ELYTRA) {
                        maceStates.remove(mobId);
                        mob.setGliding(false);
                        mob.setFallDistance(0.0f);
                    } else if (mobType == BloodMobType.SPEAR_DASHER) {
                        spearStates.remove(mobId);
                    }
                    continue;
                }

                if (mob.getTarget() == null || !mob.getTarget().equals(target)) {
                    mob.setTarget(target);
                }

                if (mobType == BloodMobType.TNT_BOMBER) {
                    tickTntBomber(mob, target, stepTicks);
                    continue;
                }
                if (mobType == BloodMobType.MACE_ELYTRA) {
                    tickMaceElytra(mob, target, stepTicks);
                    continue;
                }
                if (mobType == BloodMobType.SPEAR_DASHER) {
                    tickSpearDasher(mob, target, stepTicks);
                    continue;
                }
                if (mobType == BloodMobType.WEB_CART_BOMBER) {
                    tickWebCartBomber(mob, target);
                    continue;
                }
                if (mobType == BloodMobType.LIGHTNING_DROWNED) {
                    tickLightningDrowned(mob, target);
                    continue;
                }
                if (mobType == BloodMobType.NETHERPOT_ZOMBIE) {
                    tickNetherpotZombie(mob, target);
                    continue;
                }

                boolean trapped = updateStuckState(mob, target, stepTicks);
                if (trapped) {
                    farmDetector.recordTrappedMob(mob.getLocation(), target.getLocation(), mobId);
                }

                if (mobType == BloodMobType.BREACHER) {
                    tickBreacher(mob, target, stepTicks);
                } else if (mobType == BloodMobType.BUILDER) {
                    tickBuilder(mob, target, stepTicks);
                }
            }
        }

        miningStates.entrySet().removeIf(entry -> {
            if (!seenAlive.contains(entry.getKey())) {
                clearBlockDamage(entry.getValue());
                return true;
            }
            return false;
        });
        movementSamples.keySet().retainAll(seenAlive);
        placeCooldownUntil.keySet().retainAll(seenAlive);
        tntFuseRemaining.keySet().retainAll(seenAlive);
        maceStates.keySet().retainAll(seenAlive);
        spearStates.keySet().retainAll(seenAlive);
        webCartCooldownUntil.keySet().retainAll(seenAlive);
        lightningTridentCooldownUntil.keySet().retainAll(seenAlive);
        netherpotPotCooldownUntil.keySet().retainAll(seenAlive);
        netherpotDebuffCooldownUntil.keySet().retainAll(seenAlive);
        netherpotBuffCooldownUntil.keySet().retainAll(seenAlive);
    }

    private Player resolveTargetPlayer(Monster mob, List<Player> players, double maxRangeSq) {
        if (mob.getTarget() instanceof Player p && p.isValid() && !p.isDead()
                && p.getWorld().equals(mob.getWorld())
                && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
                && p.getLocation().distanceSquared(mob.getLocation()) <= maxRangeSq) {
            return p;
        }
        Location mLoc = mob.getLocation();
        Player nearest = null;
        double bestSq = maxRangeSq;
        for (Player p : players) {
            double dSq = p.getLocation().distanceSquared(mLoc);
            if (dSq < bestSq) {
                bestSq = dSq;
                nearest = p;
            }
        }
        return nearest;
    }

    /**
     * Only flags a mob as trapped when it is genuinely stuck (barely moving for >= 2.5s or trapped in water/vertical pit),
     * NOT simply because a player is behind a normal house wall.
     */
    private boolean updateStuckState(Monster mob, Player target, int stepTicks) {
        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        double dx = tLoc.getX() - mLoc.getX();
        double dz = tLoc.getZ() - mLoc.getZ();
        double dy = tLoc.getY() - mLoc.getY();
        double horizSq = dx * dx + dz * dz;

        MovementSample sample = movementSamples.computeIfAbsent(mob.getUniqueId(), k -> {
            MovementSample s = new MovementSample();
            s.x = mLoc.getX();
            s.y = mLoc.getY();
            s.z = mLoc.getZ();
            return s;
        });

        double movedSq = square(mLoc.getX() - sample.x) + square(mLoc.getY() - sample.y) + square(mLoc.getZ() - sample.z);
        sample.x = mLoc.getX();
        sample.y = mLoc.getY();
        sample.z = mLoc.getZ();

        boolean hasLos = mob.hasLineOfSight(target);
        if (horizSq <= 4.0 && Math.abs(dy) <= 1.8 && hasLos) {
            sample.stuckTicks = 0;
            return false;
        }

        boolean inWater = mLoc.getBlock().isLiquid();
        boolean verticalTrap = Math.abs(dy) >= 2.5 && horizSq <= 196.0;
        boolean barelyMoved = movedSq < 0.05 && horizSq <= 484.0;

        if (barelyMoved || inWater || (verticalTrap && !hasLos)) {
            sample.stuckTicks += stepTicks;
        } else {
            sample.stuckTicks = Math.max(0, sample.stuckTicks - stepTicks);
        }

        return sample.stuckTicks >= 50; // 2.5 seconds of genuine stuckness
    }

    private void tickBreacher(Monster mob, Player target, int stepTicks) {
        if (!farmDetector.isInActiveFarmZone(mob.getLocation())) {
            resetMining(mob.getUniqueId());
            return;
        }

        Block blockToMine = findBlockingBlockTowards(mob, target);
        if (blockToMine == null || !farmDetector.canMobBreakBlock(blockToMine)) {
            resetMining(mob.getUniqueId());
            return;
        }

        advanceMining(mob, blockToMine, stepTicks);
    }

    private void tickBuilder(Monster mob, Player target, int stepTicks) {
        if (!farmDetector.isInActiveFarmZone(mob.getLocation())) {
            resetMining(mob.getUniqueId());
            return;
        }

        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        World world = mLoc.getWorld();
        double dy = tLoc.getY() - mLoc.getY();
        double horizDist = Math.hypot(tLoc.getX() - mLoc.getX(), tLoc.getZ() - mLoc.getZ());

        int placed = factory.getPlacedBlocksCount(mob);
        boolean canPlaceMore = placed < config.getMaxBlocksPlacedPerMob()
                && tickCounter >= placeCooldownUntil.getOrDefault(mob.getUniqueId(), 0L);

        // 1. Pillar UP if target is higher (e.g. player on AFK ledge / sky farm)
        if (canPlaceMore && dy >= 1.6 && horizDist <= 16.0) {
            Block headCeiling = mLoc.clone().add(0, 2, 0).getBlock();
            if (!headCeiling.isPassable()) {
                if (farmDetector.canMobBreakBlock(headCeiling)) {
                    advanceMining(mob, headCeiling, stepTicks);
                }
                return;
            }

            Block feetBlock = mLoc.getBlock();
            if (farmDetector.canMobPlaceBlock(feetBlock)) {
                Material placeMat = resolveBuilderMaterial(mob);
                Location lifted = mLoc.clone().add(0, 1.05, 0);
                if (lifted.getBlock().isPassable() && lifted.clone().add(0, 1, 0).getBlock().isPassable()) {
                    resetMining(mob.getUniqueId());
                    mob.teleport(lifted);
                    mob.setVelocity(new Vector(0, 0.25, 0));
                    placeBuilderBlock(mob, feetBlock, placeMat);
                    return;
                }
            }
        }

        // 2. Bridge ACROSS air gap or water channel towards player
        if (canPlaceMore && horizDist > 2.0 && Math.abs(dy) <= 3.0) {
            Vector dir = tLoc.toVector().subtract(mLoc.toVector()).setY(0);
            if (dir.lengthSquared() > 0.01) {
                dir.normalize();
                int stepX = (int) Math.floor(mLoc.getX() + dir.getX() * 1.15);
                int stepZ = (int) Math.floor(mLoc.getZ() + dir.getZ() * 1.15);
                if (world.isChunkLoaded(stepX >> 4, stepZ >> 4)) {
                    Block bridgeSlot = world.getBlockAt(stepX, mLoc.getBlockY() - 1, stepZ);
                    Block frontSpace = world.getBlockAt(stepX, mLoc.getBlockY(), stepZ);

                    if (frontSpace.isPassable() && (bridgeSlot.getType().isAir() || bridgeSlot.isLiquid())
                            && farmDetector.canMobPlaceBlock(bridgeSlot)) {
                        Material placeMat = resolveBuilderMaterial(mob);
                        placeBuilderBlock(mob, bridgeSlot, placeMat);
                        mob.setVelocity(dir.multiply(0.28).setY(0.12));
                        return;
                    }
                }
            }
        }

        // 3. Fallback: mine blocking farm wall
        Block blocker = findBlockingBlockTowards(mob, target);
        if (blocker != null && farmDetector.canMobBreakBlock(blocker)) {
            advanceMining(mob, blocker, stepTicks);
        } else {
            resetMining(mob.getUniqueId());
        }
    }

    private void placeBuilderBlock(Monster mob, Block targetBlock, Material placeMat) {
        targetBlock.setType(placeMat, true);
        mob.swingOffHand();
        targetBlock.getWorld().playSound(targetBlock.getLocation(), Sound.BLOCK_STONE_PLACE, 0.9f, 1.0f);
        factory.incrementPlacedBlocksCount(mob);
        placeCooldownUntil.put(mob.getUniqueId(), tickCounter + config.getPlaceCooldownTicks());

        // Consume off-hand visual stack count
        EntityEquipment eq = mob.getEquipment();
        if (eq != null) {
            ItemStack off = eq.getItemInOffHand();
            if (off.getType() == placeMat) {
                if (off.getAmount() > 1) {
                    off.setAmount(off.getAmount() - 1);
                    eq.setItemInOffHand(off);
                } else {
                    eq.setItemInOffHand(null);
                }
            }
        }

        // Default config placed-blocks-persist = true (permanent!). Only auto-remove if admin explicitly sets false.
        if (!config.isPlacedBlocksPersist()) {
            Location bLoc = targetBlock.getLocation();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (bLoc.getWorld() != null && bLoc.getWorld().isChunkLoaded(bLoc.getBlockX() >> 4, bLoc.getBlockZ() >> 4)) {
                    Block b = bLoc.getBlock();
                    if (b.getType() == placeMat) {
                        b.setType(Material.AIR, true);
                    }
                }
            }, 1200L);
        }
    }

    private void tickTntBomber(Monster mob, Player target, int stepTicks) {
        UUID id = mob.getUniqueId();
        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        double dist = mLoc.distance(tLoc);

        if (updateStuckState(mob, target, stepTicks)) {
            farmDetector.recordTrappedMob(mLoc, tLoc, id);
        }

        Integer fuse = tntFuseRemaining.get(id);
        if (fuse == null) {
            boolean hasLos = mob.hasLineOfSight(target);
            boolean withinTrigger = dist <= config.getTntTriggerDistance() && hasLos;
            AttributeInstance maxHpAttr = mob.getAttribute(Attribute.MAX_HEALTH);
            double maxHp = maxHpAttr != null ? maxHpAttr.getValue() : 20.0;
            boolean lowHpClose = dist <= 5.5 && hasLos && mob.getHealth() <= maxHp * 0.30;
            boolean breachingFarmWall = config.isTntBreakBlocks()
                    && dist <= 4.8 && !hasLos && farmDetector.isInActiveFarmZone(mLoc);

            if (withinTrigger || lowHpClose || breachingFarmWall) {
                int startFuse = config.getTntFuseTicks();
                tntFuseRemaining.put(id, startFuse);
                mob.getWorld().playSound(mLoc, Sound.ENTITY_TNT_PRIMED, 1.2f, 1.0f);
                warnNearbyPlayersTnt(mLoc);
            }
            return;
        }

        int nextFuse = fuse - stepTicks;
        if (nextFuse <= 0) {
            tntFuseRemaining.remove(id);
            detonateTntBomber(mob);
            return;
        }

        tntFuseRemaining.put(id, nextFuse);
        double secLeft = nextFuse / 20.0;
        mob.customName(plugin.getMessageManager().parse(
                String.format("<#ff0022><bold>⚠ NỔ SAU %.1fs!!</bold>", secLeft)
        ));
        mob.setCustomNameVisible(true);

        Location eye = mob.getEyeLocation();
        mob.getWorld().spawnParticle(Particle.FLAME, eye, 8, 0.35, 0.35, 0.35, 0.04);
        mob.getWorld().spawnParticle(Particle.LARGE_SMOKE, eye, 4, 0.25, 0.25, 0.25, 0.02);
        float pitch = Math.min(2.0f, 0.8f + (1.0f - ((float) nextFuse / config.getTntFuseTicks())) * 1.2f);
        mob.getWorld().playSound(mLoc, Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, pitch);
    }

    private void warnNearbyPlayersTnt(Location center) {
        double warnSq = 10.0 * 10.0;
        for (Player p : center.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(center) <= warnSq) {
                plugin.getMessageManager().sendActionBar(p, "combat.tnt-fuse-warning", Map.of());
            }
        }
    }

    private void detonateTntBomber(Monster bomber) {
        Location center = bomber.getLocation().clone().add(0, 0.8, 0);
        World world = center.getWorld();
        if (world == null) {
            bomber.remove();
            return;
        }

        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 2, 0.4, 0.4, 0.4, 0);
        world.spawnParticle(Particle.FLAME, center, 35, 1.2, 1.2, 1.2, 0.12);
        world.spawnParticle(Particle.LAVA, center, 16, 1.0, 0.8, 1.0, 0.1);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.85f);

        // 1. Controlled block destruction: ONLY inside active Mob Farm Zones, NEVER Spawners or normal claims!
        double blockRadius = config.getTntBlockBlastRadius();
        int rInt = (int) Math.ceil(blockRadius);
        double rSq = blockRadius * blockRadius;
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        if (config.isTntBreakBlocks() && farmDetector.isInActiveFarmZone(center)) {
            for (int dx = -rInt; dx <= rInt; dx++) {
                int bx = cx + dx;
                for (int dz = -rInt; dz <= rInt; dz++) {
                    int bz = cz + dz;
                    if (!world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                    for (int dy = -rInt; dy <= rInt; dy++) {
                        int by = cy + dy;
                        if (by < world.getMinHeight() || by >= world.getMaxHeight()) continue;
                        double dSq = dx * dx + dy * dy + dz * dz;
                        if (dSq > rSq) continue;
                        Block block = world.getBlockAt(bx, by, bz);
                        if (!farmDetector.canMobBreakBlock(block)) {
                            continue;
                        }
                        if (dSq <= (rSq * 0.6) || ThreadLocalRandom.current().nextDouble() < 0.75) {
                            block.breakNaturally();
                        }
                    }
                }
            }
        }

        // 2. Paper 26.2 DamageType.EXPLOSION + armor-piercing true damage + Totem of Undying Bypass
        DamageSource explosionSource = DamageSource.builder(DamageType.EXPLOSION)
                .withCausingEntity(bomber)
                .withDirectEntity(bomber)
                .withDamageLocation(center)
                .build();

        double damageRadius = config.getTntDamageRadius();
        double damageRadiusSq = damageRadius * damageRadius;
        double maxBase = config.getTntBaseDamage();
        double maxTrue = config.getTntTrueDamage();
        boolean bypassTotem = config.isTntBypassTotem();
        boolean instantKill = config.isTntInstantKillPlayer();

        for (Player player : world.getPlayers()) {
            if (!player.isValid() || player.isDead() || player.isInvulnerable()) continue;
            if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) continue;
            if (!farmDetector.isLocationEligible(player.getLocation())) continue;

            double distSq = player.getLocation().distanceSquared(center);
            if (distSq > damageRadiusSq) continue;

            double dist = Math.sqrt(distSq);
            double factor = Math.max(0.25, 1.0 - (dist / damageRadius));
            double baseDmg = maxBase * factor;
            double trueDmg = maxTrue * factor;

            double effectiveTrue = instantKill ? Math.max(maxTrue, 10_000.0) : trueDmg;
            if (bypassTotem) {
                totemBypass.executeWithTotemBypass(player, () ->
                        applyExplosionToPlayer(player, bomber, center, explosionSource, baseDmg, effectiveTrue, factor, false, true));
            } else {
                EntityDamageEvent prevCause = player.getLastDamageCause();
                boolean poppedOnBase = totemBypass.executeTrackingTotemPop(player, () -> {
                    player.setNoDamageTicks(0);
                    player.damage(baseDmg, explosionSource);
                });
                // Respect plugins that cancelled explosion damage, and never double-kill after a Totem pop!
                if (!poppedOnBase && !player.isDead() && player.isValid() && isDamageAccepted(player, prevCause)) {
                    applyTrueDamageAndKnockback(player, center, explosionSource, effectiveTrue, factor, false);
                }
            }
        }

        bomber.remove();
    }

    private boolean isDamageAccepted(Player player, EntityDamageEvent prevCause) {
        EntityDamageEvent afterCause = player.getLastDamageCause();
        return afterCause != null && afterCause != prevCause && !afterCause.isCancelled();
    }

    private void applyExplosionToPlayer(Player player, Monster bomber, Location center,
                                        DamageSource explosionSource, double baseDmg, double trueDmg,
                                        double factor, boolean skipBase, boolean bypassTotem) {
        EntityDamageEvent prevCause = player.getLastDamageCause();
        if (!skipBase) {
            player.setNoDamageTicks(0);
            player.damage(baseDmg, explosionSource);
        }
        if (player.isDead() || !player.isValid()) {
            return;
        }
        // If another plugin (spawn/godmode/PvP) cancelled explosion damage, respect it!
        if (!skipBase && !isDamageAccepted(player, prevCause)) {
            return;
        }
        applyTrueDamageAndKnockback(player, center, explosionSource, trueDmg, factor, bypassTotem);
    }

    private void applyTrueDamageAndKnockback(Player player, Location center,
                                             DamageSource explosionSource, double trueDmg, double factor,
                                             boolean bypassTotem) {
        if (trueDmg > 0.0 && !player.isDead() && player.isValid()) {
            double remaining = trueDmg;
            double abs = player.getAbsorptionAmount();
            if (abs > 0.0) {
                double absorbed = Math.min(abs, remaining);
                player.setAbsorptionAmount(abs - absorbed);
                remaining -= absorbed;
            }
            if (remaining > 0.0) {
                if (remaining >= player.getHealth()) {
                    // Trigger lethal explosion damage first so protection plugins can cancel cleanly before any health clamping
                    EntityDamageEvent prevLethal = player.getLastDamageCause();
                    boolean poppedOnLethal;
                    if (bypassTotem) {
                        player.setNoDamageTicks(0);
                        player.damage(10_000.0, explosionSource);
                        poppedOnLethal = false;
                    } else {
                        poppedOnLethal = totemBypass.executeTrackingTotemPop(player, () -> {
                            player.setNoDamageTicks(0);
                            player.damage(10_000.0, explosionSource);
                        });
                    }
                    // Only force finish if Totem did NOT save the player and damage was not cancelled by a protection plugin
                    if (!poppedOnLethal && !player.isDead() && player.isValid() && isDamageAccepted(player, prevLethal)) {
                        player.setHealth(Math.min(player.getHealth(), 0.5));
                        player.setNoDamageTicks(0);
                        player.damage(10_000.0, explosionSource);
                    }
                } else {
                    player.setHealth(Math.max(0.5, player.getHealth() - remaining));
                }
            }
        }

        if (!player.isDead() && player.isValid()) {
            Vector knock = player.getLocation().toVector().subtract(center.toVector());
            if (knock.lengthSquared() < 0.01) {
                knock = new Vector(0, 1, 0);
            }
            knock.normalize().multiply(0.95 * factor).setY(0.55 * factor + 0.15);
            player.setVelocity(player.getVelocity().add(knock));
        }
    }

    /**
     * Player-style Mace + Elytra PvP AI:
     * Launches skyward with Wind Charge / Firework burst, glides into a high-speed dive toward the target,
     * delivers a fall-height-scaled Mace Smash with shockwave knockback, and Wind-Bursts back into the air.
     */
    private void tickMaceElytra(Monster mob, Player target, int stepTicks) {
        UUID id = mob.getUniqueId();
        MaceState st = maceStates.computeIfAbsent(id, k -> new MaceState());
        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        World world = mLoc.getWorld();
        if (world == null || !world.equals(tLoc.getWorld())) {
            return;
        }

        double dist = mLoc.distance(tLoc);
        long now = System.currentTimeMillis();

        if (!st.diving) {
            if (now >= st.nextLaunchMillis && dist <= 26.0 && dist >= 2.5
                    && farmDetector.isLocationEligible(tLoc) && mob.hasLineOfSight(target)) {
                // Check overhead headroom before skyward Wind Charge / Elytra launch
                if (mLoc.clone().add(0, 2, 0).getBlock().isPassable()
                        && mLoc.clone().add(0, 3, 0).getBlock().isPassable()) {
                    st.diving = true;
                    st.peakY = mLoc.getY();
                    st.airTicks = 0;
                    st.nextLaunchMillis = now + config.getMaceLaunchCooldownSeconds() * 1000L;

                    Vector horiz = tLoc.toVector().subtract(mLoc.toVector()).setY(0);
                    if (horiz.lengthSquared() > 0.01) {
                        horiz.normalize().multiply(0.55);
                    } else {
                        horiz = new Vector(0, 0, 0);
                    }
                    mob.setVelocity(horiz.setY(config.getMaceLaunchVelocityY()));
                    mob.setGliding(true);
                    world.playSound(mLoc, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.1f, 1.05f);
                    world.playSound(mLoc, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.0f, 1.15f);
                    world.spawnParticle(Particle.GUST_EMITTER_SMALL, mLoc.clone().add(0, 0.5, 0), 2, 0.2, 0.2, 0.2, 0);
                    world.spawnParticle(Particle.FIREWORK, mLoc.clone().add(0, 0.8, 0), 14, 0.35, 0.35, 0.35, 0.08);
                }
            }
            return;
        }

        st.airTicks += stepTicks;
        if (mLoc.getY() > st.peakY) {
            st.peakY = mLoc.getY();
        }

        // After ascending briefly (~0.45s), swoop aggressively onto target while gliding
        if (st.airTicks >= 10) {
            mob.setGliding(true);
            Vector toTarget = tLoc.clone().add(0, 0.6, 0).toVector().subtract(mLoc.toVector());
            if (toTarget.lengthSquared() > 0.04) {
                Vector diveVel = toTarget.normalize().multiply(config.getMaceDiveSpeed());
                if (mLoc.getY() > tLoc.getY() + 1.5) {
                    diveVel.setY(Math.min(diveVel.getY(), -0.95));
                }
                mob.setVelocity(diveVel);
                world.spawnParticle(Particle.FIREWORK, mLoc.clone().add(0, 0.8, 0), 4, 0.2, 0.2, 0.2, 0.02);
            }
        }

        boolean closeEnough = dist <= 3.6 && st.airTicks >= 10;
        boolean timedOut = st.airTicks >= 80
                || mob.isInWater() || mob.isInLava()
                || (st.airTicks >= 20 && mob.isOnGround());

        if (closeEnough) {
            double fallHeight = Math.max(2.0, st.peakY - mLoc.getY());
            double smashDamage = Math.min(config.getMaceMaxSmashDamage(), 6.0 + fallHeight * 1.45);
            st.diving = false;
            st.airTicks = 0;
            mob.setGliding(false);
            // Reset fall distance so vanilla Minecraft doesn't stack a second Mace Smash hit on the same dive
            mob.setFallDistance(0.0f);
            mob.swingMainHand();

            world.playSound(mLoc, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.35f, 0.95f);
            world.spawnParticle(Particle.GUST_EMITTER_SMALL, tLoc.clone().add(0, 0.4, 0), 4, 0.8, 0.2, 0.8, 0);
            world.spawnParticle(Particle.CRIT, tLoc.clone().add(0, 1.0, 0), 22, 0.7, 0.5, 0.7, 0.15);

            if (farmDetector.isLocationEligible(tLoc) && !target.isInvulnerable()
                    && target.getGameMode() != GameMode.CREATIVE && target.getGameMode() != GameMode.SPECTATOR) {
                double poolBefore = target.getHealth() + target.getAbsorptionAmount();
                target.damage(smashDamage, mob);
                if (!target.isDead() && target.isValid()
                        && (target.getHealth() + target.getAbsorptionAmount()) < poolBefore - 0.001) {
                    Vector push = tLoc.toVector().subtract(mLoc.toVector());
                    if (push.lengthSquared() < 0.01) push = new Vector(0, 1, 0);
                    push.normalize().multiply(1.05).setY(0.58);
                    target.setVelocity(push);
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 1, true, true));
                    plugin.getMessageManager().sendActionBar(target, "combat.mace-smash-hit", Map.of());
                }
            }

            // Wind Burst rebound after Mace Smash like a skilled PvP player
            mob.setVelocity(new Vector(0, 0.78, 0));
            world.playSound(mLoc, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.9f, 1.2f);
        } else if (timedOut) {
            st.diving = false;
            st.airTicks = 0;
            mob.setGliding(false);
            mob.setFallDistance(0.0f);
        }
    }

    /**
     * Spear Dasher PvP AI:
     * Executes rapid forward piercing dashes through the player followed by zig-zag side-strafe dashes
     * ("lướt đi lướt lại") with wind/sweep trails.
     */
    private void tickSpearDasher(Monster mob, Player target, int stepTicks) {
        UUID id = mob.getUniqueId();
        SpearState st = spearStates.computeIfAbsent(id, k -> new SpearState());
        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        World world = mLoc.getWorld();
        if (world == null || !world.equals(tLoc.getWorld())) {
            return;
        }
        double dist = mLoc.distance(tLoc);
        long now = System.currentTimeMillis();

        if (st.phase == 0) {
            if (now >= st.nextDashMillis && dist <= 18.0 && dist >= 2.0
                    && farmDetector.isLocationEligible(tLoc) && mob.hasLineOfSight(target)) {
                st.phase = 1;
                st.phaseTicks = 0;
                st.hitThisDash = false;
                st.nextDashMillis = now + config.getSpearDashCooldownSeconds() * 1000L;

                Vector dir = tLoc.toVector().subtract(mLoc.toVector()).setY(0);
                if (dir.lengthSquared() < 0.01) dir = new Vector(1, 0, 0);
                dir.normalize().multiply(config.getSpearDashSpeed()).setY(0.22);
                mob.setVelocity(dir);
                mob.swingMainHand();
                world.playSound(mLoc, Sound.ITEM_TRIDENT_RIPTIDE_2, 1.0f, 1.25f);
                world.spawnParticle(Particle.CLOUD, mLoc.clone().add(0, 0.9, 0), 10, 0.3, 0.3, 0.3, 0.05);
            }
            return;
        }

        st.phaseTicks += stepTicks;
        if (st.phase == 1) {
            world.spawnParticle(Particle.SWEEP_ATTACK, mLoc.clone().add(0, 1.0, 0), 1, 0.2, 0.2, 0.2, 0);
            if (!st.hitThisDash && dist <= 2.8) {
                st.hitThisDash = true;
                if (farmDetector.isLocationEligible(tLoc) && !target.isInvulnerable()
                        && target.getGameMode() != GameMode.CREATIVE && target.getGameMode() != GameMode.SPECTATOR) {
                    double poolBefore = target.getHealth() + target.getAbsorptionAmount();
                    target.damage(config.getSpearDashDamage(), mob);
                    if (!target.isDead() && target.isValid()
                            && (target.getHealth() + target.getAbsorptionAmount()) < poolBefore - 0.001) {
                        Vector knock = tLoc.toVector().subtract(mLoc.toVector()).setY(0);
                        if (knock.lengthSquared() < 0.01) knock = new Vector(0, 0, 1);
                        target.setVelocity(knock.normalize().multiply(0.85).setY(0.32));
                        plugin.getMessageManager().sendActionBar(target, "combat.spear-dash-hit", Map.of());
                    }
                }
            }
            if (st.phaseTicks >= 12 || st.hitThisDash) {
                // Immediately zig-zag strafe dash ("lướt qua lướt lại")
                st.phase = 2;
                st.phaseTicks = 0;
                st.strafeSign = -st.strafeSign;
                Vector toTarget = tLoc.toVector().subtract(mLoc.toVector()).setY(0);
                if (toTarget.lengthSquared() < 0.01) toTarget = new Vector(1, 0, 0);
                toTarget.normalize();
                Vector side = new Vector(-toTarget.getZ() * st.strafeSign, 0, toTarget.getX() * st.strafeSign);
                Vector strafeVel = side.multiply(config.getSpearStrafeSpeed())
                        .add(toTarget.multiply(-0.35))
                        .setY(0.24);
                mob.setVelocity(strafeVel);
                world.playSound(mLoc, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.85f, 1.35f);
                world.spawnParticle(Particle.CLOUD, mLoc.clone().add(0, 0.8, 0), 8, 0.25, 0.2, 0.25, 0.06);
            }
        } else {
            world.spawnParticle(Particle.CLOUD, mLoc.clone().add(0, 0.7, 0), 3, 0.15, 0.15, 0.15, 0.02);
            if (st.phaseTicks >= 10) {
                st.phase = 0;
                st.phaseTicks = 0;
            }
        }
    }

    /**
     * Web + TNT Minecart Bomber AI:
     * Places a temporary Cobweb at the player's feet (strictly outside GriefPrevention claims)
     * and launches an invulnerable TNT Minecart that detonates with zero block breaking.
     */
    private void tickWebCartBomber(Monster mob, Player target) {
        UUID id = mob.getUniqueId();
        long now = System.currentTimeMillis();
        if (now < webCartCooldownUntil.getOrDefault(id, 0L)) {
            return;
        }
        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        World world = mLoc.getWorld();
        if (world == null || !world.equals(tLoc.getWorld())) {
            return;
        }
        double dist = mLoc.distance(tLoc);
        if (dist > 12.0 || dist < 1.5 || !mob.hasLineOfSight(target) || !farmDetector.isLocationEligible(tLoc)) {
            return;
        }

        webCartCooldownUntil.put(id, now + config.getWebCartComboCooldownSeconds() * 1000L);
        mob.swingMainHand();

        // 1. Place temporary Cobweb at target's feet (NEVER inside GriefPrevention claims!)
        Block feetBlock = tLoc.getBlock();
        if (farmDetector.canMobPlaceTempCobweb(feetBlock)) {
            feetBlock.setType(Material.COBWEB, false);
            long expire = now + config.getWebCartWebDurationSeconds() * 1000L;
            tempCobwebs.add(new TempCobweb(world, feetBlock.getX(), feetBlock.getY(), feetBlock.getZ(), expire));
            world.playSound(tLoc, Sound.BLOCK_COBWEB_PLACE, 1.1f, 0.9f);
            plugin.getMessageManager().sendActionBar(target, "combat.web-cart-trap", Map.of());
        } else {
            // Inside claim or non-air: apply brief slowness instead of placing any block
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 2, true, true));
        }

        // 2. Launch an invulnerable visual TNT Minecart toward target (detonates cleanly with zero block damage)
        Location spawnLoc = mLoc.clone().add(0, 0.6, 0);
        Entity cart = world.spawnEntity(spawnLoc, EntityType.TNT_MINECART);
        factory.tagTempWebCart(cart);
        cart.setInvulnerable(true);
        cart.setPersistent(false);
        Vector vel = tLoc.clone().add(0, 0.4, 0).toVector().subtract(spawnLoc.toVector());
        if (vel.lengthSquared() < 0.01) vel = new Vector(0, 0.2, 0);
        cart.setVelocity(vel.normalize().multiply(Math.min(1.15, Math.max(0.55, dist * 0.14))).setY(0.28));
        world.playSound(mLoc, Sound.ENTITY_TNT_PRIMED, 1.1f, 1.15f);
        activeWebCarts.add(new ActiveWebCart(cart, id, 22));
    }

    /**
     * Lightning Drowned AI:
     * Throws PDC-tagged Lightning Tridents (non-pickupable) that summon claim-safe, fire-free lightning bolts on impact.
     */
    private void tickLightningDrowned(Monster mob, Player target) {
        UUID id = mob.getUniqueId();
        long now = System.currentTimeMillis();
        if (now < lightningTridentCooldownUntil.getOrDefault(id, 0L)) {
            return;
        }
        Location mLoc = mob.getEyeLocation();
        Location tLoc = target.getLocation().clone().add(0, 1.0, 0);
        World world = mLoc.getWorld();
        if (world == null || !world.equals(tLoc.getWorld())) {
            return;
        }
        double dist = mLoc.distance(tLoc);
        if (dist < 3.5 || dist > 22.0 || !mob.hasLineOfSight(target) || !farmDetector.isLocationEligible(tLoc)) {
            return;
        }
        lightningTridentCooldownUntil.put(id, now + config.getLightningDrownedThrowCooldownSeconds() * 1000L);

        Vector dir = tLoc.toVector().subtract(mLoc.toVector());
        if (dir.lengthSquared() < 0.01) {
            return;
        }
        dir.normalize().multiply(1.65).add(new Vector(0, Math.min(0.32, dist * 0.018), 0));
        Trident trident = mob.launchProjectile(Trident.class, dir);
        trident.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        factory.tagLightningTrident(trident);
        mob.swingMainHand();
        world.playSound(mLoc, Sound.ITEM_TRIDENT_THROW, 1.1f, 0.95f);
        world.spawnParticle(Particle.ELECTRIC_SPARK, mLoc, 10, 0.25, 0.25, 0.25, 0.08);
    }

    /**
     * Netherpot Zombie PvP AI:
     * Maintains Speed II / Strength II / Fire Resistance buffs, splashes self-heal pots when below 55% HP
     * (safely healing Undead without Instant Health inversion), and throws Weakness/Slowness debuffs + PvP lunges.
     */
    private void tickNetherpotZombie(Monster mob, Player target) {
        UUID id = mob.getUniqueId();
        long now = System.currentTimeMillis();
        Location mLoc = mob.getLocation();
        Location tLoc = target.getLocation();
        World world = mLoc.getWorld();
        if (world == null || !world.equals(tLoc.getWorld())) {
            return;
        }

        if (now >= netherpotBuffCooldownUntil.getOrDefault(id, 0L)) {
            netherpotBuffCooldownUntil.put(id, now + 12_000L);
            mob.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 320, 1, true, true));
            mob.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 320, 1, true, true));
            mob.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 320, 0, true, false));
            world.spawnParticle(Particle.WITCH, mLoc.clone().add(0, 1.2, 0), 8, 0.35, 0.5, 0.35, 0.03);
        }

        AttributeInstance maxAttr = mob.getAttribute(Attribute.MAX_HEALTH);
        double maxHp = maxAttr != null ? maxAttr.getValue() : 20.0;
        if (mob.getHealth() <= maxHp * 0.55
                && factory.getRemainingNetherpots(mob) > 0
                && now >= netherpotPotCooldownUntil.getOrDefault(id, 0L)) {
            netherpotPotCooldownUntil.put(id, now + config.getNetherpotPotCooldownSeconds() * 1000L);
            int left = factory.decrementNetherpots(mob);
            double healAmt = Math.max(8.0, maxHp * config.getNetherpotHealPercent());
            mob.setHealth(Math.min(maxHp, mob.getHealth() + healAmt));
            mob.swingOffHand();
            world.playSound(mLoc, Sound.ENTITY_SPLASH_POTION_BREAK, 1.15f, 1.05f);
            world.spawnParticle(Particle.HEART, mLoc.clone().add(0, 1.4, 0), 10, 0.45, 0.4, 0.45, 0.05);
            world.spawnParticle(Particle.WITCH, mLoc.clone().add(0, 1.0, 0), 14, 0.4, 0.4, 0.4, 0.04);

            double notifySq = 18.0 * 18.0;
            for (Player p : world.getPlayers()) {
                if (p.getLocation().distanceSquared(mLoc) <= notifySq) {
                    plugin.getMessageManager().sendActionBar(p, "combat.netherpot-heal", Map.of("left", String.valueOf(left)));
                }
            }
        }

        double dist = mLoc.distance(tLoc);
        if (dist >= 2.0 && dist <= 8.5
                && now >= netherpotDebuffCooldownUntil.getOrDefault(id, 0L)
                && mob.hasLineOfSight(target)
                && farmDetector.isLocationEligible(tLoc)) {
            netherpotDebuffCooldownUntil.put(id, now + config.getNetherpotDebuffCooldownSeconds() * 1000L);
            mob.swingOffHand();
            world.playSound(tLoc, Sound.ENTITY_SPLASH_POTION_BREAK, 1.1f, 0.85f);
            world.spawnParticle(Particle.WITCH, tLoc.clone().add(0, 1.0, 0), 16, 0.5, 0.5, 0.5, 0.05);
            if (!target.isInvulnerable()
                    && target.getGameMode() != GameMode.CREATIVE && target.getGameMode() != GameMode.SPECTATOR) {
                target.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 0, true, true));
                target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0, true, true));
                plugin.getMessageManager().sendActionBar(target, "combat.netherpot-debuff", Map.of());
            }
            Vector lunge = tLoc.toVector().subtract(mLoc.toVector()).setY(0);
            if (lunge.lengthSquared() > 0.01) {
                mob.setVelocity(lunge.normalize().multiply(0.75).setY(0.32));
                world.spawnParticle(Particle.CRIT, mLoc.clone().add(0, 1.0, 0), 8, 0.3, 0.3, 0.3, 0.08);
            }
        }
    }

    private void tickTempCobwebsAndCarts(int stepTicks) {
        long now = System.currentTimeMillis();
        tempCobwebs.removeIf(web -> now >= web.expireMillis() && clearTempCobweb(web));
        if (tempCobwebs.size() > 512) {
            tempCobwebs.subList(0, tempCobwebs.size() - 512).clear();
        }

        activeWebCarts.removeIf(ac -> {
            if (ac.cart == null || !ac.cart.isValid()) {
                return true;
            }
            ac.ticksLeft -= stepTicks;
            Location cLoc = ac.cart.getLocation();
            World w = cLoc.getWorld();
            if (w != null) {
                w.spawnParticle(Particle.FLAME, cLoc.clone().add(0, 0.6, 0), 3, 0.15, 0.15, 0.15, 0.01);
            }
            if (ac.ticksLeft <= 0) {
                detonateWebCart(ac);
                return true;
            }
            return false;
        });
    }

    private boolean clearTempCobweb(TempCobweb web) {
        if (web.world() == null) {
            return true;
        }
        if (!web.world().isChunkLoaded(web.x() >> 4, web.z() >> 4)) {
            return false;
        }
        Block b = web.world().getBlockAt(web.x(), web.y(), web.z());
        if (b.getType() == Material.COBWEB) {
            b.setType(Material.AIR, false);
        }
        return true;
    }

    private void detonateWebCart(ActiveWebCart ac) {
        Location center = ac.cart.getLocation();
        World world = center.getWorld();
        ac.cart.remove();
        if (world == null) {
            return;
        }
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.95f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1, 0, 0, 0, 0);
        world.spawnParticle(Particle.EXPLOSION, center, 8, 1.2, 0.6, 1.2, 0.05);

        Entity owner = Bukkit.getEntity(ac.ownerMobId);
        DamageSource source = owner != null
                ? DamageSource.builder(DamageType.EXPLOSION).withCausingEntity(owner).withDirectEntity(owner).build()
                : DamageSource.builder(DamageType.EXPLOSION).build();

        double radius = config.getWebCartRadius();
        double radiusSq = radius * radius;
        double maxDmg = config.getWebCartDamage();

        for (Player player : world.getPlayers()) {
            if (!player.isValid() || player.isDead() || player.isInvulnerable()) continue;
            if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) continue;
            if (!farmDetector.isLocationEligible(player.getLocation())) continue;
            double distSq = player.getLocation().distanceSquared(center);
            if (distSq > radiusSq) continue;

            double factor = Math.max(0.35, 1.0 - (Math.sqrt(distSq) / radius));
            player.damage(maxDmg * factor, source);
        }
    }

    private Block findBlockingBlockTowards(Monster mob, Player target) {
        Location eye = mob.getEyeLocation();
        Location targetMid = target.getLocation().clone().add(0, 0.9, 0);
        Vector toTarget = targetMid.toVector().subtract(eye.toVector());
        double dist = toTarget.length();
        if (dist < 0.1) {
            return null;
        }
        Vector dir = toTarget.clone().normalize();

        RayTraceResult ray = mob.getWorld().rayTraceBlocks(eye, dir, Math.min(2.6, dist), FluidCollisionMode.NEVER, true);
        if (ray != null && ray.getHitBlock() != null && !ray.getHitBlock().isPassable()) {
            return ray.getHitBlock();
        }

        double dy = target.getLocation().getY() - mob.getLocation().getY();
        if (dy >= 2.0) {
            Block ceiling = mob.getLocation().clone().add(0, 2, 0).getBlock();
            if (!ceiling.isPassable()) {
                return ceiling;
            }
        } else if (dy <= -2.0) {
            Block floor = mob.getLocation().clone().add(0, -1, 0).getBlock();
            if (!floor.isPassable()) {
                return floor;
            }
        }

        Vector horiz = new Vector(dir.getX(), 0, dir.getZ());
        if (horiz.lengthSquared() > 0.001) {
            horiz.normalize();
            Location frontBase = mob.getLocation().clone().add(horiz.getX() * 0.95, 0, horiz.getZ() * 0.95);
            if (!frontBase.getWorld().isChunkLoaded(frontBase.getBlockX() >> 4, frontBase.getBlockZ() >> 4)) {
                return null;
            }
            Block frontEye = frontBase.clone().add(0, 1, 0).getBlock();
            if (!frontEye.isPassable()) {
                return frontEye;
            }
            Block frontFeet = frontBase.getBlock();
            if (!frontFeet.isPassable()) {
                return frontFeet;
            }
        }

        return null;
    }

    private void advanceMining(Monster mob, Block block, int stepTicks) {
        UUID mobId = mob.getUniqueId();
        Location bLoc = block.getLocation();

        MiningState state = miningStates.computeIfAbsent(mobId, k -> {
            MiningState s = new MiningState();
            s.sourceId = mob.getEntityId();
            return s;
        });

        if (state.blockLoc == null || !state.blockLoc.equals(bLoc)) {
            clearBlockDamage(state);
            state.blockLoc = bLoc.clone();
            state.progress = 0.0f;
        }

        swapToolVisualIfNeeded(mob, block.getType());

        float hardness = Math.max(0.35f, block.getType().getHardness());
        double tierEff = factory.getGearTier(mob).getMiningEfficiency();
        double secondsToBreak = Math.max(0.5, (hardness * 1.15 * config.getMineSpeedMultiplier()) / tierEff);
        float delta = (float) ((stepTicks / 20.0) / secondsToBreak);

        state.progress = Math.min(1.0f, state.progress + delta);
        mob.swingMainHand();

        sendBlockDamage(bLoc, state.progress, state.sourceId);
        World world = bLoc.getWorld();
        Location center = bLoc.clone().add(0.5, 0.5, 0.5);
        world.spawnParticle(Particle.BLOCK, center, 6, 0.25, 0.25, 0.25, block.getBlockData());
        world.playSound(center, block.getBlockSoundGroup().getHitSound(), 0.75f, 1.0f);

        if (state.progress >= 1.0f) {
            sendBlockDamage(bLoc, 0.0f, state.sourceId);
            world.playSound(center, block.getBlockSoundGroup().getBreakSound(), 1.0f, 0.95f);
            world.spawnParticle(Particle.BLOCK, center, 18, 0.35, 0.35, 0.35, block.getBlockData());

            ItemStack tool = mob.getEquipment() != null ? mob.getEquipment().getItemInMainHand() : null;
            if (tool != null && !tool.getType().isAir()) {
                block.breakNaturally(tool);
            } else {
                block.breakNaturally();
            }
            if (!block.getType().isAir()) {
                block.setType(Material.AIR, true);
            }
            state.blockLoc = null;
            state.progress = 0.0f;
        }
    }

    private void swapToolVisualIfNeeded(Monster mob, Material blockMat) {
        EntityEquipment eq = mob.getEquipment();
        if (eq == null) return;
        ItemStack main = eq.getItemInMainHand();
        ItemStack off = eq.getItemInOffHand();
        boolean needsShovel = isShovelMaterial(blockMat);
        boolean holdingShovel = main.getType().name().endsWith("_SHOVEL");
        boolean offIsShovel = off.getType().name().endsWith("_SHOVEL");
        boolean offIsPick = off.getType().name().endsWith("_PICKAXE");

        if (needsShovel && !holdingShovel && offIsShovel) {
            eq.setItemInMainHand(off);
            eq.setItemInOffHand(main);
        } else if (!needsShovel && holdingShovel && offIsPick) {
            eq.setItemInMainHand(off);
            eq.setItemInOffHand(main);
        }
    }

    private boolean isShovelMaterial(Material mat) {
        String n = mat.name();
        return mat == Material.DIRT || mat == Material.GRASS_BLOCK || mat == Material.COARSE_DIRT
                || mat == Material.PODZOL || mat == Material.SAND || mat == Material.RED_SAND
                || mat == Material.GRAVEL || mat == Material.CLAY || mat == Material.SOUL_SAND
                || mat == Material.SOUL_SOIL || mat == Material.MUD || mat == Material.SNOW_BLOCK
                || n.endsWith("_CONCRETE_POWDER");
    }

    private Material resolveBuilderMaterial(Monster mob) {
        EntityEquipment eq = mob.getEquipment();
        if (eq != null) {
            Material offMat = eq.getItemInOffHand().getType();
            if (offMat.isBlock() && offMat.isSolid()) {
                return offMat;
            }
        }
        List<Material> list = config.getBuilderBlocks();
        return list.isEmpty() ? Material.COBBLESTONE : list.get(0);
    }

    private void resetMining(UUID mobId) {
        MiningState state = miningStates.remove(mobId);
        if (state != null) {
            clearBlockDamage(state);
        }
    }

    private void clearBlockDamage(MiningState state) {
        if (state.blockLoc != null && state.blockLoc.getWorld() != null) {
            sendBlockDamage(state.blockLoc, 0.0f, state.sourceId);
        }
    }

    private void sendBlockDamage(Location loc, float progress, int sourceId) {
        World world = loc.getWorld();
        if (world == null) return;
        float clamped = Math.max(0.0f, Math.min(1.0f, progress));
        for (Player p : world.getPlayers()) {
            if (p.getLocation().distanceSquared(loc) <= 36.0 * 36.0) {
                p.sendBlockDamage(loc, clamped, sourceId);
            }
        }
    }

    private static double square(double v) {
        return v * v;
    }
}
