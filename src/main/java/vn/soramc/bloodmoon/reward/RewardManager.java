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
import org.bukkit.inventory.meta.ItemMeta;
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
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        if (config.isEquipmentDropEnabled() && rnd.nextDouble() < config.getEquipmentDropChance(mobType.isMutant())) {
            ItemStack droppedPiece = pickEquippedGearDrop(mob);
            if (droppedPiece != null) {
                event.getDrops().add(droppedPiece);
            }
        }

        // 3. Low-chance rare item drop
        if (config.isRareDropEnabled() && rnd.nextDouble() < config.getRareDropChance(mobType.isMutant())) {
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

        // 4. Player stats & 10-kill -> $2,000 Vault milestone
        if (killer == null) {
            return;
        }

        plugin.getBloodMoonManager().recordBloodMoonKill(mob.getWorld(), killer);
        int killsRequired = config.getKillsRequiredForReward();
        PlayerStats stats = storage.getOrCreateStats(killer.getUniqueId(), killer.getName());
        int milestonesHit = stats.recordKill(killer.getName(), mobType.isMutant(), killsRequired);

        double rewardPerMilestone = config.getKillMilestoneMoney();
        if (config.isKillMilestoneEnabled() && milestonesHit > 0 && rewardPerMilestone > 0.0) {
            double totalPayout = milestonesHit * rewardPerMilestone;
            String todayUtc7 = TimeUtil.todayDateKey();
            double dailyCap = config.getDailyMoneyCapUtc7();

            if (dailyCap > 0.0) {
                double earnedToday = stats.getDailyMoneyEarned(todayUtc7);
                double remainingCap = Math.max(0.0, dailyCap - earnedToday);
                if (remainingCap <= 0.0) {
                    messages.send(killer, "rewards.daily-cap-reached");
                    totalPayout = 0.0;
                } else {
                    totalPayout = Math.min(totalPayout, remainingCap);
                }
            }

            if (totalPayout > 0.0) {
                if (!vault.isAvailable()) {
                    vault.setup(); // Lazy retry in case economy provider registered late
                }
                if (vault.isAvailable()) {
                    if (vault.deposit(killer, totalPayout)) {
                        stats.recordMoneyEarned(totalPayout, todayUtc7);
                        int nightKills = plugin.getBloodMoonManager().getPlayerNightKills(killer.getUniqueId());
                        killer.playSound(killer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);
                        messages.send(killer, "rewards.milestone-achieved", Map.of(
                                "required", String.valueOf(killsRequired),
                                "reward", formatMoney(totalPayout),
                                "night_kills", String.valueOf(nightKills)
                        ));
                    }
                } else if (!warnedNoVault) {
                    warnedNoVault = true;
                    plugin.getLogger().warning("Vault Economy provider not found — Blood Moon money milestone payouts are skipped until an Economy plugin is active.");
                }
            }
        } else if (config.isKillMilestoneEnabled()) {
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
        if (mat == Material.TNT || mat == Material.FLINT_AND_STEEL || mat.isBlock()) {
            return;
        }
        if (mat.getMaxDurability() > 0) {
            list.add(item);
        }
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
