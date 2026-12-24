package vn.soramc.bloodmoon.mob;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Executes special active abilities for the 5 Mutant mob classes with NaN, chunk-load,
 * safe-zone, and vertical-clearance safety guards.
 */
public final class MutantAbilityController {

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final BloodMobFactory factory;

    private final Map<UUID, Long> abilityCooldowns = new HashMap<>();
    private BukkitTask task;

    public MutantAbilityController(SoraBloodMoonPlugin plugin, ConfigManager config, BloodMobFactory factory) {
        this.plugin = plugin;
        this.config = config;
        this.factory = factory;
    }

    public void start() {
        stop();
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        abilityCooldowns.clear();
    }

    private void tick() {
        long now = System.currentTimeMillis();
        Set<UUID> alive = new HashSet<>();

        for (World world : Bukkit.getWorlds()) {
            if (!config.isWorldAllowed(world.getName()) || world.getPlayers().isEmpty()) {
                continue;
            }
            boolean bloodMoonActive = plugin.getBloodMoonManager().isBloodMoonActive(world);
            for (Entity entity : world.getEntitiesByClass(Monster.class)) {
                if (!(entity instanceof Monster mob) || !mob.isValid() || mob.isDead()) {
                    continue;
                }
                BloodMobType type = factory.getMobType(mob);
                if (type == null) {
                    continue;
                }
                if (!bloodMoonActive && !factory.isAdminTestSpawn(mob)) {
                    if (config.isDespawnSpecialMobsOnEnd()) {
                        plugin.getBloodMoonManager().killRemainingBloodMoonMob(mob);
                    }
                    continue;
                }

                UUID id = mob.getUniqueId();
                if (type == BloodMobType.BLOOD_WITCH) {
                    alive.add(id);
                    tickBloodWitchSupport(mob, world, now);
                    continue;
                }

                if (!type.isBossTier()) {
                    continue;
                }

                alive.add(id);

                if (!(mob.getTarget() instanceof Player target) || !target.isValid() || target.isDead()) {
                    continue;
                }
                if (target.getGameMode() == GameMode.CREATIVE || target.getGameMode() == GameMode.SPECTATOR) {
                    continue;
                }
                if (!target.getWorld().equals(world)) {
                    continue;
                }

                long cdUntil = abilityCooldowns.getOrDefault(id, 0L);
                if (now < cdUntil) {
                    continue;
                }

                double dist = mob.getLocation().distance(target.getLocation());
                boolean isTitan = type.isTitan();
                boolean used = switch (type) {
                    case MUTANT_ZOMBIE, TITAN_ZOMBIE -> performZombieAbility(mob, target, dist, isTitan);
                    case MUTANT_SKELETON, TITAN_SKELETON -> performSkeletonVolley(mob, target, dist, isTitan);
                    case MUTANT_CREEPER, TITAN_CREEPER -> performCreeperLeap(mob, target, dist, isTitan);
                    case MUTANT_SPIDER, TITAN_SPIDER -> performSpiderPounce(mob, target, dist, isTitan);
                    case MUTANT_ENDERMAN, TITAN_ENDERMAN -> performEndermanBlink(mob, target, dist);
                    default -> false;
                };

                if (used) {
                    int cdSec = switch (type) {
                        case MUTANT_ZOMBIE, TITAN_ZOMBIE -> config.getMutantCooldownSeconds("zombie-slam", 8);
                        case MUTANT_SKELETON, TITAN_SKELETON -> config.getMutantCooldownSeconds("skeleton-volley", 6);
                        case MUTANT_CREEPER, TITAN_CREEPER -> config.getMutantCooldownSeconds("creeper-leap", 7);
                        case MUTANT_SPIDER, TITAN_SPIDER -> config.getMutantCooldownSeconds("spider-pounce", 6);
                        case MUTANT_ENDERMAN, TITAN_ENDERMAN -> config.getMutantCooldownSeconds("enderman-pull", 9);
                        default -> 8;
                    };
                    abilityCooldowns.put(id, now + cdSec * 1000L);
                }
            }
        }

        abilityCooldowns.keySet().retainAll(alive);
    }

    private boolean performZombieAbility(Monster mob, Player target, double dist, boolean isTitan) {
        Location center = mob.getLocation();
        double slamRange = isTitan ? 7.5 : 5.2;
        if (dist <= slamRange) {
            World w = center.getWorld();
            w.playSound(center, Sound.ENTITY_RAVAGER_ROAR, isTitan ? 1.5f : 1.1f, isTitan ? 0.55f : 0.75f);
            w.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, isTitan ? 1.2f : 0.8f, 0.85f);
            w.spawnParticle(Particle.EXPLOSION, center.clone().add(0, 0.4, 0), isTitan ? 14 : 8, isTitan ? 2.5 : 1.5, 0.4, isTitan ? 2.5 : 1.5, 0.05);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, center.clone().add(0, 0.3, 0), isTitan ? 28 : 18, isTitan ? 3.2 : 2.0, 0.2, isTitan ? 3.2 : 2.0, 0.05);

            double hitRadSq = (slamRange + 0.5) * (slamRange + 0.5);
            double slamDmg = isTitan ? 11.0 : 7.0;
            for (Player p : w.getPlayers()) {
                if (!p.isValid() || p.isDead() || p.isInvulnerable()) continue;
                if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
                if (!plugin.getMobFarmDetector().isLocationEligible(p.getLocation())) continue;
                if (p.getLocation().distanceSquared(center) <= hitRadSq) {
                    double poolBefore = p.getHealth() + p.getAbsorptionAmount();
                    p.damage(slamDmg, mob);
                    if (!p.isDead() && p.isValid() && (p.getHealth() + p.getAbsorptionAmount()) < poolBefore - 0.001) {
                        Vector push = p.getLocation().toVector().subtract(center.toVector());
                        if (push.lengthSquared() < 0.01) push = new Vector(0, 1, 0);
                        push.normalize().multiply(0.85).setY(0.68);
                        p.setVelocity(push);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, true, true));
                        plugin.getMessageManager().sendActionBar(p, "combat.mutant-slam-hit", Map.of());
                    }
                }
            }
            return true;
        } else if (dist <= 13.0 && mob.hasLineOfSight(target)) {
            Vector delta = target.getLocation().toVector().subtract(center.toVector());
            if (delta.lengthSquared() < 0.01) return false;
            mob.setVelocity(delta.normalize().multiply(0.95).setY(0.45));
            center.getWorld().playSound(center, Sound.ENTITY_ZOMBIE_AMBIENT, 1.2f, 0.55f);
            return true;
        }
        return false;
    }

    private boolean performSkeletonVolley(Monster mob, Player target, double dist, boolean isTitan) {
        if (dist < 3.0 || dist > 26.0 || !mob.hasLineOfSight(target)) {
            return false;
        }
        Location eye = mob.getEyeLocation();
        Vector rawDir = target.getEyeLocation().toVector().subtract(eye.toVector());
        if (rawDir.lengthSquared() < 0.01) return false;
        Vector baseDir = rawDir.normalize();

        double[] yawOffsets = isTitan ? new double[]{-0.28, -0.14, 0.0, 0.14, 0.28} : new double[]{-0.17, 0.0, 0.17};
        for (double angle : yawOffsets) {
            Vector dir = baseDir.clone().rotateAroundY(angle).multiply(1.75);
            Arrow arrow = mob.launchProjectile(Arrow.class, dir);
            arrow.setDamage(arrow.getDamage() * 1.35);
            arrow.addCustomEffect(new PotionEffect(PotionEffectType.POISON, 80, 0), true);
            arrow.addCustomEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 0), true);
        }
        mob.getWorld().playSound(eye, Sound.ENTITY_SKELETON_SHOOT, 1.2f, 0.7f);
        return true;
    }

    private boolean performCreeperLeap(Monster mob, Player target, double dist, boolean isTitan) {
        Location center = mob.getLocation();
        World w = center.getWorld();
        double shockDist = isTitan ? 6.2 : 4.2;
        if (dist <= shockDist && mob.hasLineOfSight(target)) {
            // Non-block-breaking shockwave blast (matches GUI & README description while staying 100% Claim-safe)
            w.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, isTitan ? 1.4f : 1.0f, isTitan ? 0.85f : 1.15f);
            w.spawnParticle(Particle.EXPLOSION, center.clone().add(0, 0.6, 0), isTitan ? 12 : 6, isTitan ? 2.0 : 1.2, 0.6, isTitan ? 2.0 : 1.2, 0.05);
            double radSq = (shockDist + 0.5) * (shockDist + 0.5);
            double dmg = isTitan ? 10.0 : 6.0;
            for (Player p : w.getPlayers()) {
                if (!p.isValid() || p.isDead() || p.isInvulnerable()) continue;
                if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
                if (!plugin.getMobFarmDetector().isLocationEligible(p.getLocation())) continue;
                if (p.getLocation().distanceSquared(center) <= radSq) {
                    double poolBefore = p.getHealth() + p.getAbsorptionAmount();
                    p.damage(dmg, mob);
                    if (!p.isDead() && p.isValid() && (p.getHealth() + p.getAbsorptionAmount()) < poolBefore - 0.001) {
                        Vector push = p.getLocation().toVector().subtract(center.toVector());
                        if (push.lengthSquared() < 0.01) push = new Vector(0, 1, 0);
                        push.normalize().multiply(0.95).setY(0.45);
                        p.setVelocity(push);
                    }
                }
            }
            return true;
        }
        if (dist < 4.2 || dist > 12.0 || !mob.hasLineOfSight(target)) {
            return false;
        }
        Vector delta = target.getLocation().toVector().subtract(center.toVector());
        if (delta.lengthSquared() < 0.01) return false;
        mob.setVelocity(delta.normalize().multiply(0.9).setY(0.52));
        w.playSound(center, Sound.ENTITY_CREEPER_PRIMED, 1.1f, 0.75f);
        w.spawnParticle(Particle.SMOKE, center.clone().add(0, 0.5, 0), 15, 0.4, 0.4, 0.4, 0.06);
        return true;
    }

    private boolean performSpiderPounce(Monster mob, Player target, double dist, boolean isTitan) {
        if (dist < 0.6 || dist > (isTitan ? 15.0 : 11.0) || !mob.hasLineOfSight(target)) {
            return false;
        }
        Vector delta = target.getLocation().toVector().subtract(mob.getLocation().toVector());
        if (delta.lengthSquared() < 0.04) {
            return false;
        }
        Vector pounce = delta.normalize().multiply(1.15).setY(0.42);
        mob.setVelocity(pounce);
        mob.getWorld().playSound(mob.getLocation(), Sound.ENTITY_SPIDER_AMBIENT, 1.2f, 0.65f);
        if (dist <= 4.0 && !target.isInvulnerable() && plugin.getMobFarmDetector().isLocationEligible(target.getLocation())) {
            target.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 80, 1, true, true));
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 1, true, true));
        }
        return true;
    }

    private boolean performEndermanBlink(Monster mob, Player target, double dist) {
        if (dist < 6.0 || dist > 18.0 || !mob.hasLineOfSight(target)) {
            return false;
        }
        Vector behind = target.getLocation().getDirection().setY(0);
        if (behind.lengthSquared() < 0.01) behind = new Vector(1, 0, 0);
        behind.normalize().multiply(-2.2);
        Location dest = target.getLocation().clone().add(behind);
        World w = mob.getWorld();
        if (!w.isChunkLoaded(dest.getBlockX() >> 4, dest.getBlockZ() >> 4)) {
            return false;
        }
        // Scaled Mutant Enderman needs solid non-liquid floor + 4 blocks vertical clearance
        Block floor = dest.clone().add(0, -1, 0).getBlock();
        if (!floor.getType().isSolid() || floor.isLiquid()) {
            return false;
        }
        for (int dy = 0; dy <= 3; dy++) {
            Block space = dest.clone().add(0, dy, 0).getBlock();
            if (!space.isPassable() || space.isLiquid()) {
                return false;
            }
        }
        w.spawnParticle(Particle.PORTAL, mob.getLocation().add(0, 1, 0), 25, 0.5, 1.0, 0.5, 0.2);
        mob.teleport(dest);
        w.spawnParticle(Particle.PORTAL, dest.clone().add(0, 1, 0), 25, 0.5, 1.0, 0.5, 0.2);
        w.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.7f);
        if (!target.isInvulnerable() && plugin.getMobFarmDetector().isLocationEligible(target.getLocation())) {
            target.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, true, true));
        }
        return true;
    }

    /**
     * Blood Witch Support AI:
     * Follows nearby Blood Moon allies (prioritizing Titans, Mutants, Mace-Elytra, and injured mobs)
     * and throws real splash potions of Healing, Strength, and Invisibility to buff them.
     */
    private void tickBloodWitchSupport(Monster witch, World world, long now) {
        double range = config.getWitchSupportRange();
        double rangeSq = range * range;
        Location wLoc = witch.getLocation();

        LivingEntity bestAlly = null;
        double bestScore = -1.0;

        for (Entity nearby : witch.getNearbyEntities(range, 10.0, range)) {
            if (!(nearby instanceof Monster ally) || ally.getUniqueId().equals(witch.getUniqueId())) {
                continue;
            }
            if (!ally.isValid() || ally.isDead() || !factory.isBloodMoonMob(ally)) {
                continue;
            }
            BloodMobType allyType = factory.getMobType(ally);
            if (allyType == null || allyType == BloodMobType.BLOOD_WITCH || allyType == BloodMobType.TNT_BOMBER) {
                continue;
            }
            double dSq = ally.getLocation().distanceSquared(wLoc);
            if (dSq > rangeSq) {
                continue;
            }
            double score = 10.0 - Math.sqrt(dSq) * 0.25;
            if (allyType.isTitan()) score += 25.0;
            else if (allyType.isMutant() || allyType == BloodMobType.MACE_ELYTRA) score += 15.0;
            var maxAttr = ally.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            if (maxAttr != null && ally.getHealth() < maxAttr.getValue() * 0.75) {
                score += 20.0;
            }
            if (score > bestScore) {
                bestScore = score;
                bestAlly = ally;
            }
        }

        if (bestAlly == null) {
            return;
        }

        // Gently follow the ally if drifting too far (> 7 blocks), without entering safe zones
        double allyDistSq = bestAlly.getLocation().distanceSquared(wLoc);
        if (allyDistSq > 49.0 && plugin.getMobFarmDetector().isLocationEligible(bestAlly.getLocation())) {
            Vector follow = bestAlly.getLocation().toVector().subtract(wLoc.toVector()).setY(0);
            if (follow.lengthSquared() > 0.01) {
                witch.setVelocity(follow.normalize().multiply(0.38).setY(0.15));
            }
        }

        UUID id = witch.getUniqueId();
        long cdUntil = abilityCooldowns.getOrDefault(id, 0L);
        if (now < cdUntil || !witch.hasLineOfSight(bestAlly)) {
            return;
        }

        var maxAttr = bestAlly.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        boolean needsHeal = maxAttr != null && bestAlly.getHealth() < maxAttr.getValue() * 0.75;
        boolean needsStrength = !bestAlly.hasPotionEffect(PotionEffectType.STRENGTH);
        boolean needsInvis = !bestAlly.hasPotionEffect(PotionEffectType.INVISIBILITY);

        String kind;
        Color potionColor;
        if (needsHeal) {
            kind = "HEAL";
            potionColor = Color.fromRGB(248, 36, 35);
        } else if (needsStrength) {
            kind = "STRENGTH";
            potionColor = Color.fromRGB(147, 36, 35);
        } else if (needsInvis) {
            kind = "INVISIBILITY";
            potionColor = Color.fromRGB(127, 131, 146);
        } else {
            return;
        }

        Location eye = witch.getEyeLocation();
        Vector toAlly = bestAlly.getLocation().clone().add(0, 1.0, 0).toVector().subtract(eye.toVector());
        double dist = Math.max(1.0, toAlly.length());
        Vector launchVel = toAlly.normalize().multiply(Math.min(1.15, 0.55 + dist * 0.05)).setY(0.28 + Math.min(0.25, dist * 0.02));

        ThrownPotion thrown = witch.launchProjectile(ThrownPotion.class, launchVel);
        ItemStack potionItem = new ItemStack(Material.SPLASH_POTION);
        if (potionItem.getItemMeta() instanceof PotionMeta meta) {
            meta.setColor(potionColor);
            potionItem.setItemMeta(meta);
        }
        thrown.setItem(potionItem);
        factory.tagSupportPotion(thrown, kind);

        world.playSound(eye, Sound.ENTITY_WITCH_THROW, 1.0f, 1.0f);
        world.spawnParticle(Particle.WITCH, eye, 8, 0.3, 0.3, 0.3, 0.05);
        abilityCooldowns.put(id, now + config.getWitchSupportCooldownSeconds() * 1000L);
    }
}
