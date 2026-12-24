package vn.soramc.bloodmoon.mob;

import org.bukkit.entity.EntityType;

import java.util.Locale;

/**
 * Archetypes of Blood Moon enhanced, apocalypse, PvP specialist (Mace+Elytra, Spear Dasher, Web+TNT Cart),
 * Support Witch, Mutant, and Titan mobs.
 * Uses BMP Unicode symbols only so names render cleanly on both vanilla Java & Bedrock/Geyser clients.
 */
public enum BloodMobType {

    ENHANCED("Quái Trăng Máu", "<#ff5555>☠ Quái Trăng Máu", false, false, EntityType.ZOMBIE),
    BREACHER("Thợ Phá Farm", "<#ffaa00>⛏ Quái Phá Farm", false, false, EntityType.ZOMBIE),
    BUILDER("Thợ Bắc Block", "<#ff8833>⚒ Quái Bắc Block", false, false, EntityType.ZOMBIE),
    TNT_BOMBER("Cảm Tử TNT", "<#ff0044><bold>⚠ Cảm Tử TNT</bold>", false, false, EntityType.ZOMBIE),
    MACE_ELYTRA("Chiến Thần Mace", "<#00e5ff><bold>⚔ Chiến Thần Mace</bold>", false, false, EntityType.ZOMBIE),
    SPEAR_DASHER("Kỵ Sĩ Giáo", "<#00ffaa><bold>⚡ Kỵ Sĩ Giáo</bold>", false, false, EntityType.HUSK),
    WEB_CART_BOMBER("Bẫy Nhện Xe TNT", "<#ff6600><bold>❖ Bẫy Nhện Xe TNT</bold>", false, false, EntityType.ZOMBIE),
    LIGHTNING_DROWNED("Chết Đuối Đinh Ba Sét", "<#00ccff><bold>⚡ Chết Đuối Đinh Ba Sét</bold>", false, false, EntityType.DROWNED),
    NETHERPOT_ZOMBIE("Zombie Netherpot", "<#aa33ff><bold>⚗ Zombie Netherpot</bold>", false, false, EntityType.ZOMBIE),
    BLOOD_WITCH("Phù Thủy Trăng Máu", "<#aa00ff><bold>✦ Phù Thủy Hỗ Trợ</bold>", false, false, EntityType.WITCH),
    MUTANT_ZOMBIE("Zombie Đột Biến", "<#cc0000><bold>☠ Zombie Đột Biến</bold>", true, false, EntityType.ZOMBIE),
    MUTANT_SKELETON("Skeleton Đột Biến", "<#cc2222><bold>☠ Skeleton Đột Biến</bold>", true, false, EntityType.SKELETON),
    MUTANT_CREEPER("Creeper Đột Biến", "<#aa0033><bold>☠ Creeper Đột Biến</bold>", true, false, EntityType.CREEPER),
    MUTANT_SPIDER("Nhện Đột Biến", "<#990044><bold>☠ Nhện Đột Biến</bold>", true, false, EntityType.SPIDER),
    MUTANT_ENDERMAN("Enderman Đột Biến", "<#8800aa><bold>☠ Enderman Đột Biến</bold>", true, false, EntityType.ENDERMAN),
    TITAN_ZOMBIE("Zombie Khổng Lồ", "<#880000><bold>☠ Zombie Khổng Lồ</bold>", false, true, EntityType.ZOMBIE),
    TITAN_SKELETON("Skeleton Khổng Lồ", "<#991111><bold>☠ Skeleton Khổng Lồ</bold>", false, true, EntityType.SKELETON),
    TITAN_CREEPER("Creeper Khổng Lồ", "<#770022><bold>☠ Creeper Khổng Lồ</bold>", false, true, EntityType.CREEPER),
    TITAN_SPIDER("Nhện Khổng Lồ", "<#660033><bold>☠ Nhện Khổng Lồ</bold>", false, true, EntityType.SPIDER),
    TITAN_ENDERMAN("Enderman Khổng Lồ", "<#6600aa><bold>☠ Enderman Khổng Lồ</bold>", false, true, EntityType.ENDERMAN);

    private final String plainName;
    private final String miniMessageName;
    private final boolean mutant;
    private final boolean titan;
    private final EntityType defaultEntityType;

    BloodMobType(String plainName, String miniMessageName, boolean mutant, boolean titan, EntityType defaultEntityType) {
        this.plainName = plainName;
        this.miniMessageName = miniMessageName;
        this.mutant = mutant;
        this.titan = titan;
        this.defaultEntityType = defaultEntityType;
    }

    public String getPlainName() {
        return plainName;
    }

    public String getMiniMessageName() {
        return miniMessageName;
    }

    public boolean isMutant() {
        return mutant;
    }

    public boolean isTitan() {
        return titan;
    }

    public boolean isBossTier() {
        return mutant || titan;
    }

    public boolean isSpecialOrBoss() {
        return this != ENHANCED;
    }

    public EntityType getDefaultEntityType() {
        return defaultEntityType;
    }

    public static BloodMobType fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return BloodMobType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
