package vn.soramc.bloodmoon.mob;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;
import vn.soramc.bloodmoon.config.ConfigManager;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Equips 90% of Blood Moon mobs with Iron, Diamond, or Netherite armor + role-appropriate weapons/tools.
 * Tags every generated gear piece with a PDC key and forces vanilla drop chances to 0.0f so RewardManager
 * can NEVER duplicate player-dropped items.
 */
public final class GearLoadoutService {

    public enum GearTier {
        IRON(1.0),
        DIAMOND(1.35),
        NETHERITE(1.65);

        private final double miningEfficiency;

        GearTier(double miningEfficiency) {
            this.miningEfficiency = miningEfficiency;
        }

        public double getMiningEfficiency() {
            return miningEfficiency;
        }
    }

    private final ConfigManager config;
    private final NamespacedKey keyPluginGear;

    public GearLoadoutService(SoraBloodMoonPlugin plugin, ConfigManager config) {
        this.config = config;
        this.keyPluginGear = new NamespacedKey(plugin, "bloodmoon_gear");
    }

    public boolean isPluginGeneratedGear(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(keyPluginGear, PersistentDataType.BYTE);
    }

    public ItemStack stripGearTag(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().remove(keyPluginGear);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack tagAsPluginGear(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(keyPluginGear, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public GearTier equipMob(LivingEntity entity, BloodMobType mobType) {
        EntityEquipment eq = entity.getEquipment();
        if (eq == null) {
            return null;
        }
        if (!supportsVisibleGear(entity.getType()) && mobType != BloodMobType.TNT_BOMBER) {
            return null;
        }

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        boolean forceEquip = mobType == BloodMobType.BREACHER
                || mobType == BloodMobType.BUILDER
                || mobType == BloodMobType.TNT_BOMBER
                || mobType == BloodMobType.MACE_ELYTRA
                || mobType == BloodMobType.SPEAR_DASHER
                || mobType == BloodMobType.WEB_CART_BOMBER
                || mobType == BloodMobType.LIGHTNING_DROWNED
                || mobType == BloodMobType.NETHERPOT_ZOMBIE
                || mobType.isBossTier();

        if (!forceEquip && rnd.nextDouble() > config.getEquipChance()) {
            return null;
        }

        boolean elite = mobType.isBossTier() || mobType == BloodMobType.MACE_ELYTRA
                || mobType == BloodMobType.SPEAR_DASHER || mobType == BloodMobType.WEB_CART_BOMBER
                || mobType == BloodMobType.LIGHTNING_DROWNED || mobType == BloodMobType.NETHERPOT_ZOMBIE;
        GearTier tier = rollTier(elite);
        boolean enchant = rnd.nextDouble() < config.getEnchantChance() || elite;

        // Equip armor (Iron tier or higher!)
        if (mobType == BloodMobType.TNT_BOMBER) {
            eq.setHelmet(new ItemStack(Material.TNT));
            eq.setChestplate(makeArmor(tier, ArmorSlot.CHESTPLATE, enchant));
            eq.setLeggings(makeArmor(tier, ArmorSlot.LEGGINGS, enchant));
            eq.setBoots(makeArmor(tier, ArmorSlot.BOOTS, enchant));
        } else if (mobType == BloodMobType.MACE_ELYTRA) {
            eq.setHelmet(makeArmor(tier, ArmorSlot.HELMET, true));
            eq.setChestplate(tagAsPluginGear(new ItemStack(Material.ELYTRA)));
            eq.setLeggings(makeArmor(tier, ArmorSlot.LEGGINGS, true));
            eq.setBoots(makeArmor(tier, ArmorSlot.BOOTS, true));
        } else if (mobType == BloodMobType.NETHERPOT_ZOMBIE) {
            // Classic Netherpot PvP kit: full enchanted Netherite armor (0% vanilla drop, never drops armor)
            eq.setHelmet(makeNetherpotArmor(ArmorSlot.HELMET));
            eq.setChestplate(makeNetherpotArmor(ArmorSlot.CHESTPLATE));
            eq.setLeggings(makeNetherpotArmor(ArmorSlot.LEGGINGS));
            eq.setBoots(makeNetherpotArmor(ArmorSlot.BOOTS));
        } else {
            boolean fullSet = mobType.isBossTier() || rnd.nextDouble() < 0.65;
            if (fullSet || rnd.nextDouble() < 0.85) {
                eq.setHelmet(makeArmor(tier, ArmorSlot.HELMET, enchant));
            }
            if (fullSet || rnd.nextDouble() < 0.90) {
                eq.setChestplate(makeArmor(tier, ArmorSlot.CHESTPLATE, enchant));
            }
            if (fullSet || rnd.nextDouble() < 0.80) {
                eq.setLeggings(makeArmor(tier, ArmorSlot.LEGGINGS, enchant));
            }
            if (fullSet || rnd.nextDouble() < 0.75) {
                eq.setBoots(makeArmor(tier, ArmorSlot.BOOTS, enchant));
            }
        }

        // Equip weapons / tools based on archetype
        switch (mobType) {
            case BREACHER -> {
                eq.setItemInMainHand(makePickaxe(tier, true));
                eq.setItemInOffHand(makeShovel(tier, enchant));
            }
            case BUILDER -> {
                ItemStack tool = rnd.nextBoolean() ? makePickaxe(tier, enchant) : makeSwordOrAxe(tier, enchant);
                eq.setItemInMainHand(tool);
                List<Material> blocks = config.getBuilderBlocks();
                Material blockMat = blocks.get(rnd.nextInt(blocks.size()));
                int stackAmt = Math.max(1, Math.min(blockMat.getMaxStackSize(), config.getMaxBlocksPlacedPerMob()));
                eq.setItemInOffHand(new ItemStack(blockMat, stackAmt));
            }
            case TNT_BOMBER -> {
                eq.setItemInMainHand(new ItemStack(Material.TNT));
                eq.setItemInOffHand(new ItemStack(Material.FLINT_AND_STEEL));
            }
            case MACE_ELYTRA -> {
                eq.setItemInMainHand(makeMace(tier));
                eq.setItemInOffHand(tagAsPluginGear(new ItemStack(Material.WIND_CHARGE, 8)));
            }
            case SPEAR_DASHER -> {
                eq.setItemInMainHand(makeSpear(tier));
                if (rnd.nextDouble() < 0.35) {
                    eq.setItemInOffHand(tagAsPluginGear(new ItemStack(Material.SHIELD)));
                }
            }
            case WEB_CART_BOMBER -> {
                eq.setItemInMainHand(tagAsPluginGear(new ItemStack(Material.TNT_MINECART)));
                eq.setItemInOffHand(tagAsPluginGear(new ItemStack(Material.COBWEB, 4)));
            }
            case LIGHTNING_DROWNED -> eq.setItemInMainHand(makeLightningTrident());
            case NETHERPOT_ZOMBIE -> eq.setItemInMainHand(makeNetherpotSword());
            case MUTANT_SKELETON, TITAN_SKELETON -> eq.setItemInMainHand(makeBow(tier, true));
            case MUTANT_ZOMBIE, TITAN_ZOMBIE -> {
                eq.setItemInMainHand(makeSwordOrAxe(tier, true));
                if (rnd.nextDouble() < 0.45) {
                    eq.setItemInOffHand(tagAsPluginGear(new ItemStack(Material.SHIELD)));
                }
            }
            default -> {
                if (entity instanceof AbstractSkeleton) {
                    eq.setItemInMainHand(makeBow(tier, enchant));
                } else if (entity.getType() == EntityType.PILLAGER) {
                    ItemStack crossbow = new ItemStack(Material.CROSSBOW);
                    if (enchant) {
                        crossbow.addUnsafeEnchantment(Enchantment.QUICK_CHARGE, 2);
                    }
                    eq.setItemInMainHand(tagAsPluginGear(crossbow));
                } else {
                    int roll = rnd.nextInt(100);
                    if (roll < 55) {
                        eq.setItemInMainHand(makeSwordOrAxe(tier, enchant));
                    } else if (roll < 80) {
                        eq.setItemInMainHand(makePickaxe(tier, enchant));
                    } else {
                        eq.setItemInMainHand(makeShovel(tier, enchant));
                    }
                }
            }
        }

        // Lock vanilla drop chances to 0 so RewardManager strictly controls low drop rates.
        eq.setHelmetDropChance(0.0f);
        eq.setChestplateDropChance(0.0f);
        eq.setLeggingsDropChance(0.0f);
        eq.setBootsDropChance(0.0f);
        eq.setItemInMainHandDropChance(0.0f);
        eq.setItemInOffHandDropChance(0.0f);

        return tier;
    }

    public GearTier rollTier(boolean mutant) {
        int iron = config.getTierWeightIron(mutant);
        int diamond = config.getTierWeightDiamond(mutant);
        int netherite = config.getTierWeightNetherite(mutant);
        int total = iron + diamond + netherite;
        if (total <= 0) {
            return GearTier.IRON;
        }
        int roll = ThreadLocalRandom.current().nextInt(total);
        if (roll < iron) {
            return GearTier.IRON;
        }
        if (roll < iron + diamond) {
            return GearTier.DIAMOND;
        }
        return GearTier.NETHERITE;
    }

    private boolean supportsVisibleGear(EntityType type) {
        return switch (type) {
            case ZOMBIE, HUSK, DROWNED,
                 SKELETON, STRAY, BOGGED, WITHER_SKELETON,
                 PIGLIN, PIGLIN_BRUTE, PILLAGER, VINDICATOR -> true;
            default -> false;
        };
    }

    private enum ArmorSlot {
        HELMET, CHESTPLATE, LEGGINGS, BOOTS
    }

    private ItemStack makeArmor(GearTier tier, ArmorSlot slot, boolean enchant) {
        Material mat = switch (tier) {
            case IRON -> switch (slot) {
                case HELMET -> Material.IRON_HELMET;
                case CHESTPLATE -> Material.IRON_CHESTPLATE;
                case LEGGINGS -> Material.IRON_LEGGINGS;
                case BOOTS -> Material.IRON_BOOTS;
            };
            case DIAMOND -> switch (slot) {
                case HELMET -> Material.DIAMOND_HELMET;
                case CHESTPLATE -> Material.DIAMOND_CHESTPLATE;
                case LEGGINGS -> Material.DIAMOND_LEGGINGS;
                case BOOTS -> Material.DIAMOND_BOOTS;
            };
            case NETHERITE -> switch (slot) {
                case HELMET -> Material.NETHERITE_HELMET;
                case CHESTPLATE -> Material.NETHERITE_CHESTPLATE;
                case LEGGINGS -> Material.NETHERITE_LEGGINGS;
                case BOOTS -> Material.NETHERITE_BOOTS;
            };
        };
        ItemStack item = new ItemStack(mat);
        if (enchant) {
            int lvl = ThreadLocalRandom.current().nextInt(1, tier == GearTier.NETHERITE ? 4 : 3);
            item.addEnchantment(Enchantment.PROTECTION, lvl);
        }
        return tagAsPluginGear(item);
    }

    private ItemStack makeSwordOrAxe(GearTier tier, boolean enchant) {
        boolean axe = ThreadLocalRandom.current().nextInt(100) < 35;
        Material mat = switch (tier) {
            case IRON -> axe ? Material.IRON_AXE : Material.IRON_SWORD;
            case DIAMOND -> axe ? Material.DIAMOND_AXE : Material.DIAMOND_SWORD;
            case NETHERITE -> axe ? Material.NETHERITE_AXE : Material.NETHERITE_SWORD;
        };
        ItemStack item = new ItemStack(mat);
        if (enchant) {
            int lvl = ThreadLocalRandom.current().nextInt(1, tier == GearTier.IRON ? 3 : 4);
            applyEnchantSafely(item, Enchantment.SHARPNESS, lvl);
        }
        return tagAsPluginGear(item);
    }

    public ItemStack makePickaxe(GearTier tier, boolean enchant) {
        Material mat = switch (tier) {
            case IRON -> Material.IRON_PICKAXE;
            case DIAMOND -> Material.DIAMOND_PICKAXE;
            case NETHERITE -> Material.NETHERITE_PICKAXE;
        };
        ItemStack item = new ItemStack(mat);
        if (enchant) {
            int lvl = ThreadLocalRandom.current().nextInt(2, tier == GearTier.NETHERITE ? 5 : 4);
            item.addEnchantment(Enchantment.EFFICIENCY, lvl);
        }
        return tagAsPluginGear(item);
    }

    public ItemStack makeShovel(GearTier tier, boolean enchant) {
        Material mat = switch (tier) {
            case IRON -> Material.IRON_SHOVEL;
            case DIAMOND -> Material.DIAMOND_SHOVEL;
            case NETHERITE -> Material.NETHERITE_SHOVEL;
        };
        ItemStack item = new ItemStack(mat);
        if (enchant) {
            int lvl = ThreadLocalRandom.current().nextInt(1, 4);
            item.addEnchantment(Enchantment.EFFICIENCY, lvl);
        }
        return tagAsPluginGear(item);
    }

    private ItemStack makeBow(GearTier tier, boolean enchant) {
        ItemStack bow = new ItemStack(Material.BOW);
        if (enchant) {
            int power = switch (tier) {
                case IRON -> 2;
                case DIAMOND -> 3;
                case NETHERITE -> 4;
            };
            bow.addEnchantment(Enchantment.POWER, power);
            if (ThreadLocalRandom.current().nextBoolean()) {
                bow.addEnchantment(Enchantment.PUNCH, 1);
            }
        }
        return tagAsPluginGear(bow);
    }

    public void equipTotemVisualIfFree(LivingEntity entity) {
        EntityEquipment eq = entity.getEquipment();
        if (eq == null) {
            return;
        }
        ItemStack off = eq.getItemInOffHand();
        if (off.getType().isAir()) {
            eq.setItemInOffHand(tagAsPluginGear(new ItemStack(Material.TOTEM_OF_UNDYING)));
            eq.setItemInOffHandDropChance(0.0f);
        }
    }

    private ItemStack makeMace(GearTier tier) {
        ItemStack mace = new ItemStack(Material.MACE);
        int densityLvl = switch (tier) {
            case IRON -> 1;
            case DIAMOND -> 1;
            case NETHERITE -> 2;
        };
        int windBurstLvl = switch (tier) {
            case IRON -> 1;
            case DIAMOND -> 1;
            case NETHERITE -> 2;
        };
        // Note: DENSITY and BREACH are mutually exclusive in Minecraft 1.21+
        applyEnchantSafely(mace, Enchantment.DENSITY, densityLvl);
        applyEnchantSafely(mace, Enchantment.WIND_BURST, windBurstLvl);
        return tagAsPluginGear(mace);
    }

    private ItemStack makeSpear(GearTier tier) {
        String matName = switch (tier) {
            case IRON -> "IRON_SPEAR";
            case DIAMOND -> "DIAMOND_SPEAR";
            case NETHERITE -> "NETHERITE_SPEAR";
        };
        Material spearMat = Material.matchMaterial(matName);
        if (spearMat == null) {
            spearMat = Material.TRIDENT;
        }
        ItemStack spear = new ItemStack(spearMat);
        int sharpLvl = switch (tier) {
            case IRON -> 1;
            case DIAMOND -> 2;
            case NETHERITE -> 3;
        };
        applyEnchantSafely(spear, Enchantment.SHARPNESS, sharpLvl);
        return tagAsPluginGear(spear);
    }

    private ItemStack makeLightningTrident() {
        ItemStack trident = new ItemStack(Material.TRIDENT);
        applyEnchantSafely(trident, Enchantment.CHANNELING, 1);
        applyEnchantSafely(trident, Enchantment.IMPALING, 3);
        applyEnchantSafely(trident, Enchantment.LOYALTY, 3);
        return tagAsPluginGear(trident);
    }

    private ItemStack makeNetherpotArmor(ArmorSlot slot) {
        Material mat = switch (slot) {
            case HELMET -> Material.NETHERITE_HELMET;
            case CHESTPLATE -> Material.NETHERITE_CHESTPLATE;
            case LEGGINGS -> Material.NETHERITE_LEGGINGS;
            case BOOTS -> Material.NETHERITE_BOOTS;
        };
        ItemStack item = new ItemStack(mat);
        applyEnchantSafely(item, Enchantment.PROTECTION, 4);
        return tagAsPluginGear(item);
    }

    private ItemStack makeNetherpotSword() {
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        applyEnchantSafely(sword, Enchantment.SHARPNESS, 4);
        applyEnchantSafely(sword, Enchantment.FIRE_ASPECT, 1);
        applyEnchantSafely(sword, Enchantment.KNOCKBACK, 1);
        return tagAsPluginGear(sword);
    }

    private void applyEnchantSafely(ItemStack item, Enchantment enchant, int level) {
        boolean conflicts = item.getEnchantments().keySet().stream().anyMatch(enchant::conflictsWith);
        if (enchant.canEnchantItem(item) && !conflicts) {
            item.addEnchantment(enchant, level);
        } else {
            item.addUnsafeEnchantment(enchant, level);
        }
    }
}
