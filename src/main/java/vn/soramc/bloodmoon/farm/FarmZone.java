package vn.soramc.bloodmoon.farm;

import java.util.Locale;
import java.util.Objects;

/**
 * Represents a bounded 3D region marked as either an auto-detected mob farm,
 * an admin-registered mob farm, or an admin-protected safe zone.
 *
 * Auto-detected zones carry an optional originClaimOwner so a farm detected outside a claim
 * cannot spill into a neighboring GriefPrevention claim, and a farm inside Claim A cannot spill into Claim B.
 */
public final class FarmZone {

    public enum ZoneType {
        AUTO_FARM,
        MANUAL_FARM,
        PROTECTED_SAFE
    }

    private final String id;
    private final String worldName;
    private final int centerX;
    private final int centerY;
    private final int centerZ;
    private final int radiusXZ;
    private final int radiusY;
    private final ZoneType type;
    private final String originClaimOwner; // null = wilderness (no claim) for AUTO_FARM; ignored for MANUAL/SAFE
    private volatile long expiresAtMillis;

    public FarmZone(String id, String worldName, int centerX, int centerY, int centerZ,
                    int radiusXZ, int radiusY, ZoneType type, long expiresAtMillis, String originClaimOwner) {
        this.id = id;
        this.worldName = worldName;
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radiusXZ = radiusXZ;
        this.radiusY = radiusY;
        this.type = type;
        this.expiresAtMillis = expiresAtMillis;
        this.originClaimOwner = originClaimOwner;
    }

    public String getId() {
        return id;
    }

    public String getWorldName() {
        return worldName;
    }

    public int getCenterX() {
        return centerX;
    }

    public int getCenterY() {
        return centerY;
    }

    public int getCenterZ() {
        return centerZ;
    }

    public int getRadiusXZ() {
        return radiusXZ;
    }

    public int getRadiusY() {
        return radiusY;
    }

    public ZoneType getType() {
        return type;
    }

    public String getOriginClaimOwner() {
        return originClaimOwner;
    }

    public long getExpiresAtMillis() {
        return expiresAtMillis;
    }

    public void refreshExpiry(long newExpiresAtMillis) {
        if (this.type == ZoneType.AUTO_FARM && newExpiresAtMillis > this.expiresAtMillis) {
            this.expiresAtMillis = newExpiresAtMillis;
        }
    }

    public boolean isExpired(long nowMillis) {
        return type == ZoneType.AUTO_FARM && nowMillis > expiresAtMillis;
    }

    public boolean contains(String world, int x, int y, int z) {
        if (world == null || !world.equalsIgnoreCase(this.worldName)) {
            return false;
        }
        return Math.abs(x - centerX) <= radiusXZ
                && Math.abs(z - centerZ) <= radiusXZ
                && Math.abs(y - centerY) <= radiusY;
    }

    /**
     * Enforces claim-boundary isolation for AUTO_FARM zones:
     * - If the target block is in a GP claim, AUTO_FARM matches ONLY if the farm itself originated inside that same owner's claim.
     * - If the target block is in wilderness, AUTO_FARM matches cleanly.
     */
    public boolean matchesClaimScope(String targetClaimOwner) {
        if (type != ZoneType.AUTO_FARM) {
            return true;
        }
        if (targetClaimOwner == null) {
            return true;
        }
        return Objects.equals(originClaimOwner, targetClaimOwner);
    }

    public boolean isNearCenter(String world, int x, int y, int z, int distXZ, int distY) {
        if (world == null || !world.equalsIgnoreCase(this.worldName)) {
            return false;
        }
        return Math.abs(x - centerX) <= distXZ
                && Math.abs(z - centerZ) <= distXZ
                && Math.abs(y - centerY) <= distY;
    }

    public String formatSummary() {
        String claimTag = (type == ZoneType.AUTO_FARM && originClaimOwner != null) ? " (Claim:" + originClaimOwner + ")" : "";
        return String.format(Locale.ROOT, "%s [%s%s] @ %s (%d, %d, %d) r=%d/%d",
                id, type.name(), claimTag, worldName, centerX, centerY, centerZ, radiusXZ, radiusY);
    }
}
