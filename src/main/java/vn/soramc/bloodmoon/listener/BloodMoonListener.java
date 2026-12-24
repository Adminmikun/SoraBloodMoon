package vn.soramc.bloodmoon.listener;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.GameMode;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityBreakDoorEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.event.BloodMoonManager;
import vn.soramc.bloodmoon.farm.MobFarmDetector;
import vn.soramc.bloodmoon.gui.BloodMoonGui;
import vn.soramc.bloodmoon.mob.BloodMobFactory;
import vn.soramc.bloodmoon.mob.BloodMobType;
import vn.soramc.bloodmoon.mob.TotemBypassManager;
import vn.soramc.bloodmoon.reward.RewardManager;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core event listener handling mob enhancement, farm death tracking, explosion/door/claim protection,
 * Totem of Undying bypass for TNT Bombers, Vault late-registration, bed blocking, BossBar sync,
 * and Bedrock-safe GUI interactions.
 */
public final class BloodMoonListener implements Listener {

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final BloodMoonManager bloodMoonManager;
    private final BloodMobFactory mobFactory;
    private final MobFarmDetector farmDetector;
    private final TotemBypassManager totemBypass;
    private final RewardManager rewardManager;
    private final BloodMoonGui gui;

    private final Map<UUID, Long> guiRefreshCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> armorCapHitTick = new ConcurrentHashMap<>();

    public BloodMoonListener(SoraBloodMoonPlugin plugin, ConfigManager config, BloodMoonManager bloodMoonManager,
                             BloodMobFactory mobFactory, MobFarmDetector farmDetector, TotemBypassManager totemBypass,
                             RewardManager rewardManager, BloodMoonGui gui) {
        this.plugin = plugin;
        this.config = config;
        this.bloodMoonManager = bloodMoonManager;
        this.mobFactory = mobFactory;
        this.farmDetector = farmDetector;
        this.totemBypass = totemBypass;
        this.rewardManager = rewardManager;
        this.gui = gui;
    }

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == Economy.class) {
            plugin.getVaultHook().setup();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof Monster monster)) {
            return;
        }
        if (!bloodMoonManager.isBloodMoonActive(monster.getWorld())) {
            return;
        }
        CreatureSpawnEvent.SpawnReason reason = event.getSpawnReason();
        if (reason == CreatureSpawnEvent.SpawnReason.CUSTOM || reason == CreatureSpawnEvent.SpawnReason.COMMAND) {
            return;
        }
        if ((reason == CreatureSpawnEvent.SpawnReason.SPAWNER || reason == CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER)
                && !config.isAffectSpawnerMobs()) {
            return;
        }
        if (!mobFactory.isEligibleForEnhancement(monster)) {
            return;
        }

        BloodMoonManager.BloodMoonSession session = bloodMoonManager.getSession(monster.getWorld());
        if (session != null) {
            mobFactory.enhanceExistingMob(monster, session.getNightId());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();

        if (mobFactory.isEndPurged(entity)) {
            event.getDrops().clear();
            event.setDroppedExp(0);
            return;
        }

        if (entity instanceof Monster) {
            EntityDamageEvent lastDmg = entity.getLastDamageCause();
            EntityDamageEvent.DamageCause cause = lastDmg != null ? lastDmg.getCause() : null;
            farmDetector.recordHostileDeath(entity.getLocation(), cause);
        }

        if (!mobFactory.isBloodMoonMob(entity)) {
            return;
        }
        BloodMobType mobType = mobFactory.getMobType(entity);
        if (mobType != null) {
            rewardManager.handleBloodMoonMobDeath(event, entity, mobType);
        }
    }

    /**
     * Protects Mace-Elytra mobs from fall damage and executes the 1-5 Mob Totem of Undying system.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof LivingEntity living) || entity instanceof Player) {
            return;
        }
        if (!mobFactory.isBloodMoonMob(living)) {
            return;
        }

        BloodMobType mobType = mobFactory.getMobType(living);
        if (mobType == BloodMobType.MACE_ELYTRA && event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            event.setCancelled(true);
            return;
        }

        if (event.getCause() == EntityDamageEvent.DamageCause.VOID
                || event.getCause() == EntityDamageEvent.DamageCause.KILL) {
            return;
        }

        int totems = mobFactory.getRemainingTotems(living);
        if (totems > 0 && living.getHealth() - event.getFinalDamage() <= 0.0) {
            event.setCancelled(true);
            int remaining = mobFactory.decrementTotems(living);

            AttributeInstance maxHpAttr = living.getAttribute(Attribute.MAX_HEALTH);
            double maxHp = maxHpAttr != null ? maxHpAttr.getValue() : 20.0;
            living.setHealth(Math.min(maxHp, Math.max(6.0, maxHp * 0.25)));
            living.setFireTicks(0);
            living.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 120, 1, true, true));
            living.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 120, 1, true, true));
            living.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 300, 0, true, true));

            living.getWorld().playSound(living.getLocation(), Sound.ITEM_TOTEM_USE, 1.0f, 1.0f);
            living.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, living.getLocation().add(0, 1.0, 0), 32, 0.5, 0.7, 0.5, 0.25);

            if (remaining <= 0) {
                EntityEquipment eq = living.getEquipment();
                if (eq != null) {
                    ItemStack off = eq.getItemInOffHand();
                    if (mobFactory.getGearService().isPluginGeneratedGear(off)
                            && off.getType() == org.bukkit.Material.TOTEM_OF_UNDYING) {
                        eq.setItemInOffHand(null);
                    }
                }
            }

            String mobLabel = mobType != null ? mobType.getPlainName() : "Quái Trăng Máu";
            double notifySq = 18.0 * 18.0;
            for (Player p : living.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(living.getLocation()) <= notifySq) {
                    plugin.getMessageManager().sendActionBar(p, "combat.mob-totem-pop", Map.of(
                            "mob", mobLabel,
                            "left", String.valueOf(remaining)
                    ));
                }
            }
        }
    }

    /**
     * Intercepts Blood Witch support splash potions so they ONLY heal/buff Blood Moon mobs
     * (including healing Undead Zombies/Skeletons cleanly instead of damaging them with Instant Health!).
     */
    /**
     * Ensures even vanilla Drowned trident throws from LIGHTNING_DROWNED are tagged and non-pickupable.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLightningTridentLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof Trident trident)) {
            return;
        }
        if (trident.getShooter() instanceof Entity shooter
                && mobFactory.getMobType(shooter) == BloodMobType.LIGHTNING_DROWNED) {
            trident.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            mobFactory.tagLightningTrident(trident);
        }
    }

    /**
     * Strikes claim-safe, fire-free visual lightning + controlled AoE damage when a Lightning Drowned's trident lands.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onLightningTridentHit(ProjectileHitEvent event) {
        Projectile proj = event.getEntity();
        if (!mobFactory.isLightningTrident(proj)) {
            return;
        }
        var hitLoc = event.getHitEntity() != null
                ? event.getHitEntity().getLocation()
                : proj.getLocation();
        var world = hitLoc.getWorld();
        Entity shooter = proj.getShooter() instanceof Entity s ? s : null;
        proj.remove();
        if (world == null) {
            return;
        }

        // Visual-only lightning: zero fire, zero block/claim damage, zero Villager/Creeper conversion!
        world.strikeLightningEffect(hitLoc);
        world.playSound(hitLoc, Sound.ITEM_TRIDENT_THUNDER, 1.15f, 1.05f);
        world.spawnParticle(Particle.ELECTRIC_SPARK, hitLoc.clone().add(0, 1.0, 0), 22, 0.7, 0.7, 0.7, 0.12);

        double radius = config.getLightningDrownedStrikeRadius();
        double radiusSq = radius * radius;
        double strikeDmg = config.getLightningDrownedStrikeDamage();

        for (Player player : world.getPlayers()) {
            if (!player.isValid() || player.isDead() || player.isInvulnerable()) continue;
            if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) continue;
            if (!farmDetector.isLocationEligible(player.getLocation())) continue;
            if (player.getLocation().distanceSquared(hitLoc) > radiusSq) continue;

            if (shooter != null && shooter.isValid()) {
                player.damage(strikeDmg, shooter);
            } else {
                player.damage(strikeDmg);
            }
            plugin.getMessageManager().sendActionBar(player, "combat.lightning-trident-hit", Map.of());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        String kind = mobFactory.getSupportPotionKind(event.getPotion());
        if (kind == null) {
            return;
        }
        event.setCancelled(true);

        var center = event.getPotion().getLocation();
        var world = center.getWorld();
        if (world == null) {
            return;
        }

        double splashRadSq = 4.5 * 4.5;
        for (Entity nearby : world.getNearbyEntities(center, 4.5, 4.5, 4.5)) {
            if (!(nearby instanceof Monster ally) || !ally.isValid() || ally.isDead()) {
                continue;
            }
            if (!mobFactory.isBloodMoonMob(ally)) {
                continue;
            }
            if (ally.getLocation().distanceSquared(center) > splashRadSq) {
                continue;
            }
            switch (kind) {
                case "HEAL" -> {
                    AttributeInstance maxAttr = ally.getAttribute(Attribute.MAX_HEALTH);
                    double maxHp = maxAttr != null ? maxAttr.getValue() : 20.0;
                    double healAmt = Math.max(4.0, maxHp * config.getWitchHealPercent());
                    ally.setHealth(Math.min(maxHp, ally.getHealth() + healAmt));
                    world.spawnParticle(Particle.HEART, ally.getLocation().add(0, 1.4, 0), 6, 0.4, 0.4, 0.4, 0.05);
                }
                case "STRENGTH" -> {
                    ally.addPotionEffect(new PotionEffect(
                            PotionEffectType.STRENGTH,
                            config.getWitchStrengthSeconds() * 20,
                            1, true, true));
                    world.spawnParticle(Particle.ANGRY_VILLAGER, ally.getLocation().add(0, 1.4, 0), 5, 0.35, 0.35, 0.35, 0.05);
                }
                case "INVISIBILITY" -> {
                    ally.addPotionEffect(new PotionEffect(
                            PotionEffectType.INVISIBILITY,
                            config.getWitchInvisibilitySeconds() * 20,
                            0, true, false));
                    world.spawnParticle(Particle.CLOUD, ally.getLocation().add(0, 1.0, 0), 8, 0.4, 0.5, 0.4, 0.03);
                }
                default -> {}
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityResurrect(EntityResurrectEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            // Prevent vanilla off-hand Totem from double-popping Blood Moon mobs (handled by PDC 1-5 counter)
            if (mobFactory.isBloodMoonMob(event.getEntity())) {
                event.setCancelled(true);
            }
            return;
        }
        if (totemBypass.shouldBypassTotem(player.getUniqueId())) {
            if (!event.isCancelled()) {
                event.setCancelled(true);
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.2f, 0.7f);
                plugin.getMessageManager().send(player, "combat.tnt-totem-pierced", Map.of());
            }
            return;
        }
        if (!event.isCancelled()) {
            totemBypass.recordTotemPopIfTracked(player.getUniqueId());
        }
    }

    /**
     * Enforces Farm-Only & Spawner-Safe block destruction on all Blood Moon mob/projectile explosions.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTempCartPrime(ExplosionPrimeEvent event) {
        if (mobFactory.isTempWebCart(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTempCartDamage(VehicleDamageEvent event) {
        if (mobFactory.isTempWebCart(event.getVehicle())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTempCartDestroy(VehicleDestroyEvent event) {
        if (mobFactory.isTempWebCart(event.getVehicle())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        Entity entity = event.getEntity();
        if (mobFactory.isTempWebCart(entity)) {
            event.blockList().clear();
            event.setCancelled(true);
            return;
        }
        boolean isBloodMobBlast = mobFactory.isBloodMoonMob(entity);
        if (!isBloodMobBlast && entity instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) {
            isBloodMobBlast = mobFactory.isBloodMoonMob(shooter);
        }
        if (!isBloodMobBlast) {
            return;
        }
        event.blockList().removeIf(block -> !farmDetector.canMobBreakBlock(block));
    }

    /**
     * Prevents Blood Moon Endermen from picking up blocks outside active FarmZones or breaking Spawners.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (!mobFactory.isBloodMoonMob(event.getEntity())) {
            return;
        }
        if (!farmDetector.canMobBreakBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    /**
     * Prevents Hard-difficulty Blood Moon Zombies from breaking doors outside active FarmZones.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityBreakDoor(EntityBreakDoorEvent event) {
        if (!mobFactory.isBloodMoonMob(event.getEntity())) {
            return;
        }
        if (!farmDetector.canMobBreakBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    /**
     * Prevents remaining Blood Moon mobs from targeting/chasing players once Blood Moon has ended,
     * and kills any stray mob that survived in an unloaded chunk.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBloodMobTarget(EntityTargetLivingEntityEvent event) {
        if (event.getTarget() == null) {
            return;
        }
        if (!(event.getEntity() instanceof LivingEntity living) || !mobFactory.isBloodMoonMob(living)) {
            return;
        }
        if (mobFactory.isEndPurged(living)) {
            event.setCancelled(true);
            return;
        }
        if (!bloodMoonManager.isBloodMoonActive(living.getWorld())
                && !mobFactory.isAdminTestSpawn(living)) {
            event.setCancelled(true);
            if (config.isDespawnSpecialMobsOnEnd()) {
                bloodMoonManager.killRemainingBloodMoonMob(living);
            }
        }
    }

    /**
     * Cleans up any Blood Moon mobs or temporary TNT carts that were in unloaded chunks when Blood Moon ended.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (!config.isDespawnSpecialMobsOnEnd()) {
            return;
        }
        var world = event.getWorld();
        if (!config.isWorldAllowed(world.getName()) || bloodMoonManager.isBloodMoonActive(world)) {
            return;
        }
        for (Entity entity : event.getEntities()) {
            if (mobFactory.isTempWebCart(entity)) {
                entity.remove();
                continue;
            }
            if (entity instanceof LivingEntity living
                    && mobFactory.isBloodMoonMob(living)
                    && !mobFactory.isAdminTestSpawn(living)) {
                mobFactory.clearTotems(living);
                mobFactory.markEndPurged(living);
                if (living instanceof org.bukkit.entity.Mob mob) {
                    mob.setTarget(null);
                    mob.setAware(false);
                }
                living.setAI(false);
                Bukkit.getScheduler().runTask(plugin, () -> bloodMoonManager.killRemainingBloodMoonMob(living));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBedEnter(PlayerBedEnterEvent event) {
        if (!config.isDisableBedSleep()) {
            return;
        }
        Player player = event.getPlayer();
        if (bloodMoonManager.isBloodMoonActive(player.getWorld())) {
            event.setCancelled(true);
            plugin.getMessageManager().send(player, "bloodmoon.bed-blocked");
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        bloodMoonManager.syncPlayerBossBar(event.getPlayer());
    }

    /**
     * Tracks hits dealt by Blood Moon mobs to players so armor durability loss can be capped
     * without reducing incoming combat damage.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBloodMoonDamagePlayer(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Entity damager = event.getDamager();
        Entity attacker = damager;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) {
            attacker = shooter;
        }
        if (mobFactory.getMobType(attacker) == BloodMobType.MACE_ELYTRA) {
            armorCapHitTick.put(player.getUniqueId(), Bukkit.getCurrentTick());
        } else {
            armorCapHitTick.remove(player.getUniqueId());
        }
    }

    /**
     * Caps armor durability damage taken specifically from MACE_ELYTRA mobs so players still take
     * full combat damage without shredding their armor durability.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerArmorItemDamage(PlayerItemDamageEvent event) {
        int maxDurabilityDmg = config.getMaceMaxArmorDurabilityDamagePerHit();
        if (maxDurabilityDmg < 0) {
            return;
        }
        Player player = event.getPlayer();
        Integer hitTick = armorCapHitTick.get(player.getUniqueId());
        if (hitTick == null || Math.abs(Bukkit.getCurrentTick() - hitTick) > 1) {
            return;
        }
        if (!isEquippedArmorPiece(player, event.getItem())) {
            return;
        }
        if (maxDurabilityDmg == 0) {
            event.setCancelled(true);
        } else if (event.getDamage() > maxDurabilityDmg) {
            event.setDamage(maxDurabilityDmg);
        }
    }

    private boolean isEquippedArmorPiece(Player player, ItemStack damagedItem) {
        if (damagedItem == null || damagedItem.getType().isAir()) {
            return false;
        }
        for (ItemStack armor : player.getInventory().getArmorContents()) {
            if (armor != null && (armor == damagedItem || armor.equals(damagedItem))) {
                return true;
            }
        }
        return false;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        bloodMoonManager.hideAllBossBars(player);
        totemBypass.clear(uuid);
        farmDetector.clearPlayerCooldown(uuid);
        guiRefreshCooldown.remove(uuid);
        armorCapHitTick.remove(uuid);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        bloodMoonManager.syncPlayerBossBar(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGuiClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof BloodMoonGui.BloodMoonGuiHolder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null
                || !(event.getClickedInventory().getHolder() instanceof BloodMoonGui.BloodMoonGuiHolder)) {
            return;
        }

        int slot = event.getSlot();
        if (slot == BloodMoonGui.SLOT_CLOSE) {
            // Defer close by 1 tick for Bukkit/Bedrock-Geyser safety
            Bukkit.getScheduler().runTask(plugin, () -> player.closeInventory());
        } else if (slot == BloodMoonGui.SLOT_STATUS) {
            long now = System.currentTimeMillis();
            long last = guiRefreshCooldown.getOrDefault(player.getUniqueId(), 0L);
            if (now - last >= 1000L) {
                guiRefreshCooldown.put(player.getUniqueId(), now);
                // Refresh in-place without closing/reopening inventory (prevents Bedrock auto-close!)
                gui.populate(player, event.getView().getTopInventory());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGuiDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BloodMoonGui.BloodMoonGuiHolder) {
            event.setCancelled(true);
        }
    }
}
