package vn.soramc.bloodmoon.reward;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;
import vn.soramc.bloodmoon.config.MessageManager;
import vn.soramc.bloodmoon.hook.VaultHook;
import vn.soramc.bloodmoon.mob.BloodMobType;
import vn.soramc.bloodmoon.mob.GearLoadoutService;
import vn.soramc.bloodmoon.storage.PlayerStats;
import vn.soramc.bloodmoon.storage.StorageManager;
import vn.soramc.bloodmoon.util.TimeUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Handles Blood Moon mob death rewards:
 * - Anti-AFK EXP boost (only when player killed and vanilla EXP > 0).
 * - Anti-dupe equipped gear drop (ONLY rolls items tagged by GearLoadoutService with worn durability).
 * - Low-chance rare bonus drops.
 * - Accurate Vault kill milestone payout (default: 10 kills -> $2,000) with UTC+7 daily cap & wolf-kill guard.
 */
public final class RewardManager {

    private final SoraBloodMoonPlugin plugin;
    private final ConfigManager config;
    private final MessageManager messages;
    private final StorageManager storage;
    private final VaultHook vault;
    private final Map<UUID, Long> capNoticeCooldown = new ConcurrentHashMap<>();
    private boolean warnedNoVault = false;

    public RewardManager(SoraBloodMoonPlugin plugin, ConfigManager config, MessageManager messages,
                         StorageManager storage, VaultHook vault) {
        this.plugin = plugin;
        this.config = config;
        this.messages = messages;
        this.storage = storage;
        this.vault = vault;
    }

    public void handleBloodMoonMobDeath(EntityDeathEvent event, LivingEntity mob, BloodMobType mobType) {
        // Hard anti-farm/anti-dupe guard: Blood Moon mobs NEVER drop Mace, Elytra, Totem, Wind Charge, Spear, TNT Minecart, or Cobweb
        event.getDrops().removeIf(item -> item != null && (
                item.getType() == Material.MACE
                || item.getType() == Material.ELYTRA
                || item.getType() == Material.TOTEM_OF_UNDYING
                || item.getType() == Material.WIND_CHARGE
                || item.getType() == Material.TNT_MINECART
                || item.getType() == Material.COBWEB
                || item.getType() == Material.TRIDENT
                || item.getType().name().endsWith("_SPEAR")
        ));

        Player killer = mob.getKiller();

        // Anti-AFK guard: block wolf/tamed pet kills if configured
        if (killer != null && !config.isAllowWolfKills()
                && mob.getLastDamageCause() instanceof EntityDamageByEntityEvent dbe
                && dbe.getDamager() instanceof Tameable) {
            return;
        }

        if (config.isRequirePlayerKill() && killer == null) {
            return;
        }

        // 1. Boost EXP (only when vanilla actually drops EXP so fall/sunlight deaths don't print free orbs)
        int vanillaExp = event.getDroppedExp();
        if (vanillaExp > 0) {
            double expMult = config.getExpMultiplier(mobType);
            event.setDroppedExp((int) Math.round(vanillaExp * expMult));
        }

        // 2. Low-chance equipped gear drop (ONLY plugin-tagged gear — zero chance of duplicating player items!)
        boolean bossTier = mobType.isBossTier();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        if (mobType == BloodMobType.MACE_ELYTRA) {
            // Mace + Elytra zombies NEVER drop Mace, Elytra, or armor — at most flight Firework Rockets
            if (rnd.nextDouble() < config.getMaceFireworkDropChance()) {
                int minAmt = config.getMaceFireworkDropMin();
                int maxAmt = config.getMaceFireworkDropMax();
                int amt = minAmt >= maxAmt ? minAmt : rnd.nextInt(minAmt, maxAmt + 1);
                event.getDrops().add(createFlightFirework(amt, config.getMaceFireworkFlightPower()));
            }
        } else if (mobType == BloodMobType.NETHERPOT_ZOMBIE) {
            // Netherpot zombies NEVER drop free Prot IV Netherite gear — at most Splash Healing II potions
            if (rnd.nextDouble() < config.getNetherpotPotionDropChance()) {
                int minAmt = config.getNetherpotPotionDropMin();
                int maxAmt = config.getNetherpotPotionDropMax();
                int amt = minAmt >= maxAmt ? minAmt : rnd.nextInt(minAmt, maxAmt + 1);
                for (int i = 0; i < amt; i++) {
                    event.getDrops().add(createSplashHealingPotion());
                }
            }
        } else {
            if (config.isEquipmentDropEnabled() && rnd.nextDouble() < config.getEquipmentDropChance(bossTier)) {
                ItemStack droppedPiece = pickEquippedGearDrop(mob);
                if (droppedPiece != null) {
                    event.getDrops().add(droppedPiece);
                }
            }

            // 3. Low-chance rare item drop
            if (config.isRareDropEnabled() && rnd.nextDouble() < config.getRareDropChance(bossTier)) {
                ItemStack rareItem = rollRareDrop();
                if (rareItem != null) {
                    event.getDrops().add(rareItem);
                    if (killer != null) {
                        messages.send(killer, "rewards.rare-drop-notice", Map.of(
                                "item", formatMaterialName(rareItem.getType()) + " x" + rareItem.getAmount()
                        ));
                    }
                }
            }
        }

        // 4. Player stats & direct per-kill Vault reward (500đ normal, 1,000đ Mutant/Titan) + optional milestone
        if (killer == null) {
            return;
        }

        plugin.getBloodMoonManager().recordBloodMoonKill(mob.getWorld(), killer);
        int killsRequired = config.getKillsRequiredForReward();
        PlayerStats stats = storage.getOrCreateStats(killer.getUniqueId(), killer.getName());
        int milestonesHit = stats.recordKill(killer.getName(), bossTier, killsRequired);
        String todayUtc7 = TimeUtil.todayDateKey();
        double dailyCap = config.getDailyMoneyCapUtc7();
        int nightKills = plugin.getBloodMoonManager().getPlayerNightKills(killer.getUniqueId());

        if (config.isPerKillMoneyEnabled()) {
            double killReward = config.getPerKillMoney(mobType);
            if (killReward > 0.0) {
                double payout = applyDailyCap(killer, stats, todayUtc7, dailyCap, killReward);
                if (payout > 0.0 && depositViaVault(killer, payout)) {
                    stats.recordMoneyEarned(payout, todayUtc7);
                    messages.sendActionBar(killer, "rewards.kill-money-actionbar", Map.of(
                            "mob", mobType.getPlainName(),
                            "reward", formatMoney(payout),
                            "night_kills", String.valueOf(nightKills)
                    ));
                }
            }
        }

        double rewardPerMilestone = config.getKillMilestoneMoney();
        if (config.isKillMilestoneEnabled() && milestonesHit > 0 && rewardPerMilestone > 0.0) {
            double totalPayout = applyDailyCap(killer, stats, todayUtc7, dailyCap, milestonesHit * rewardPerMilestone);
            if (totalPayout > 0.0 && depositViaVault(killer, totalPayout)) {
                stats.recordMoneyEarned(totalPayout, todayUtc7);
                killer.playSound(killer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);
                messages.send(killer, "rewards.milestone-achieved", Map.of(
                        "required", String.valueOf(killsRequired),
                        "reward", formatMoney(totalPayout),
                        "night_kills", String.valueOf(nightKills)
                ));
            }
        } else if (config.isKillMilestoneEnabled() && !config.isPerKillMoneyEnabled()) {
            messages.sendActionBar(killer, "rewards.kill-progress-actionbar", Map.of(
                    "progress", String.valueOf(stats.getMilestoneProgress()),
                    "required", String.valueOf(killsRequired),
                    "reward", formatMoney(rewardPerMilestone)
            ));
        }

        storage.saveStatsAsync(stats);
    }

    private ItemStack pickEquippedGearDrop(LivingEntity mob) {
        EntityEquipment eq = mob.getEquipment();
        if (eq == null) {
            return null;
        }
        GearLoadoutService gearService = plugin.getBloodMobFactory().getGearService();
        List<ItemStack> candidates = new ArrayList<>(6);
        addIfDroppablePluginGear(gearService, candidates, eq.getHelmet());
        addIfDroppablePluginGear(gearService, candidates, eq.getChestplate());
        addIfDroppablePluginGear(gearService, candidates, eq.getLeggings());
        addIfDroppablePluginGear(gearService, candidates, eq.getBoots());
        addIfDroppablePluginGear(gearService, candidates, eq.getItemInMainHand());
        addIfDroppablePluginGear(gearService, candidates, eq.getItemInOffHand());

        if (candidates.isEmpty()) {
            return null;
        }

        ItemStack picked = gearService.stripGearTag(
                candidates.get(ThreadLocalRandom.current().nextInt(candidates.size())).clone()
        );
        picked.setAmount(1);

        ItemMeta meta = picked.getItemMeta();
        int maxDur = picked.getType().getMaxDurability();
        if (meta instanceof Damageable damageable && maxDur > 0) {
            double minRemain = config.getEquipmentMinDurabilityRatio();
            double maxRemain = config.getEquipmentMaxDurabilityRatio();
            double remainRatio = minRemain >= maxRemain
                    ? minRemain
                    : ThreadLocalRandom.current().nextDouble(minRemain, maxRemain);
            int damage = (int) Math.round(maxDur * (1.0 - remainRatio));
            damageable.setDamage(Math.max(1, Math.min(maxDur - 1, damage)));
            picked.setItemMeta(meta);
        }
        return picked;
    }

    private void addIfDroppablePluginGear(GearLoadoutService gearService, List<ItemStack> list, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return;
        }
        if (!gearService.isPluginGeneratedGear(item)) {
            return;
        }
        Material mat = item.getType();
        if (mat == Material.TNT || mat == Material.FLINT_AND_STEEL || mat == Material.TOTEM_OF_UNDYING
                || mat == Material.ELYTRA || mat == Material.MACE || mat == Material.WIND_CHARGE
                || mat == Material.TNT_MINECART || mat == Material.COBWEB || mat == Material.TRIDENT
                || mat.name().endsWith("_SPEAR") || mat.isBlock()) {
            return;
        }
        if (mat.getMaxDurability() > 0) {
            list.add(item);
        }
    }

    private ItemStack createSplashHealingPotion() {
        ItemStack pot = new ItemStack(Material.SPLASH_POTION, 1);
        if (pot.getItemMeta() instanceof PotionMeta pm) {
            pm.setBasePotionType(PotionType.STRONG_HEALING);
            pot.setItemMeta(pm);
        }
        return pot;
    }

    private ItemStack createFlightFirework(int amount, int power) {
        ItemStack rocket = new ItemStack(Material.FIREWORK_ROCKET, Math.max(1, amount));
        if (rocket.getItemMeta() instanceof FireworkMeta fwMeta) {
            fwMeta.setPower(Math.max(1, Math.min(3, power)));
            rocket.setItemMeta(fwMeta);
        }
        return rocket;
    }

    private ItemStack rollRareDrop() {
        List<ConfigManager.RareDropEntry> pool = config.getRareDropPool();
        if (pool.isEmpty()) {
            return null;
        }
        int totalWeight = 0;
        for (ConfigManager.RareDropEntry entry : pool) {
            totalWeight += entry.weight();
        }
        if (totalWeight <= 0) {
            return null;
        }
        int roll = ThreadLocalRandom.current().nextInt(totalWeight);
        int cursor = 0;
        for (ConfigManager.RareDropEntry entry : pool) {
            cursor += entry.weight();
            if (roll < cursor) {
                return new ItemStack(entry.material(), entry.amount());
            }
        }
        return null;
    }

    private double applyDailyCap(Player killer, PlayerStats stats, String todayUtc7, double dailyCap, double requested) {
        if (dailyCap <= 0.0) {
            return requested;
        }
        double earnedToday = stats.getDailyMoneyEarned(todayUtc7);
        double remainingCap = Math.max(0.0, dailyCap - earnedToday);
        if (remainingCap <= 0.0) {
            long now = System.currentTimeMillis();
            Long lastNotice = capNoticeCooldown.get(killer.getUniqueId());
            if (lastNotice == null || now - lastNotice >= 60_000L) {
                if (capNoticeCooldown.size() > 512) {
                    capNoticeCooldown.clear();
                }
                capNoticeCooldown.put(killer.getUniqueId(), now);
                messages.send(killer, "rewards.daily-cap-reached");
            }
            return 0.0;
        }
        return Math.min(requested, remainingCap);
    }

    private boolean depositViaVault(Player killer, double amount) {
        if (!vault.isAvailable()) {
            vault.setup();
        }
        if (vault.isAvailable()) {
            return vault.deposit(killer, amount);
        }
        if (!warnedNoVault) {
            warnedNoVault = true;
            plugin.getLogger().warning("Vault Economy provider not found — Blood Moon money payouts are skipped until an Economy plugin is active.");
        }
        return false;
    }

    private static String formatMoney(double amount) {
        return String.format(Locale.US, "%,.0f", amount);
    }

    private String formatMaterialName(Material mat) {
        String[] parts = mat.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!sb.isEmpty()) sb.append(' ');
            if (!p.isEmpty()) {
                sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
            }
        }
        return sb.toString();
    }
}
