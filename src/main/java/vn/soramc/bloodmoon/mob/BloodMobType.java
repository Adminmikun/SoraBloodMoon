package vn.soramc.bloodmoon.mob;

import org.bukkit.entity.EntityType;

import java.util.Locale;

/**
 * Archetypes of Blood Moon enhanced and apocalypse mobs.
 * Uses BMP Unicode symbols only so names render cleanly on both vanilla Java & Bedrock/Geyser clients.
 */
public enum BloodMobType {

    ENHANCED("Quái Trăng Máu", "<#ff5555>☠ Quái Trăng Máu", false, EntityType.ZOMBIE),
    BREACHER("Thợ Phá Farm", "<#ffaa00>⛏ Quái Phá Farm", false, EntityType.ZOMBIE),
    BUILDER("Thợ Bắc Block", "<#ff8833>⚒ Quái Bắc Block", false, EntityType.ZOMBIE),
    TNT_BOMBER("Cảm Tử TNT", "<#ff0044><bold>⚠ Cảm Tử TNT</bold>", false, EntityType.ZOMBIE),
    MUTANT_ZOMBIE("Zombie Đột Biến", "<#cc0000><bold>☠ Zombie Đột Biến</bold>", true, EntityType.ZOMBIE),
    MUTANT_SKELETON("Skeleton Đột Biến", "<#cc2222><bold>☠ Skeleton Đột Biến</bold>", true, EntityType.SKELETON),
    MUTANT_CREEPER("Creeper Đột Biến", "<#aa0033><bold>☠ Creeper Đột Biến</bold>", true, EntityType.CREEPER),
    MUTANT_SPIDER("Nhện Đột Biến", "<#990044><bold>☠ Nhện Đột Biến</bold>", true, EntityType.SPIDER),
    MUTANT_ENDERMAN("Enderman Đột Biến", "<#8800aa><bold>☠ Enderman Đột Biến</bold>", true, EntityType.ENDERMAN);

    private final String plainName;
    private final String miniMessageName;
    private final boolean mutant;
    private final EntityType defaultEntityType;

    BloodMobType(String plainName, String miniMessageName, boolean mutant, EntityType defaultEntityType) {
        this.plainName = plainName;
        this.miniMessageName = miniMessageName;
        this.mutant = mutant;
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
