package vn.soramc.bloodmoon.hook;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;
import vn.soramc.bloodmoon.SoraBloodMoonPlugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Zero-dependency reflection hook for GriefPrevention (v16–v18).
 * Queries claim ownership/presence cleanly without requiring JitPack compile dependencies.
 */
public final class GriefPreventionHook {

    private boolean available;
    private Object dataStore;
    private Method getClaimAtMethod;
    private Method getOwnerNameMethod;

    public GriefPreventionHook(SoraBloodMoonPlugin plugin) {
        Plugin gp = Bukkit.getPluginManager().getPlugin("GriefPrevention");
        if (gp == null || !gp.isEnabled()) {
            this.available = false;
            return;
        }
        try {
            Class<?> gpClass = gp.getClass();
            Field dataStoreField = gpClass.getField("dataStore");
            Object ds = dataStoreField.get(gp);
            if (ds == null) {
                this.available = false;
                return;
            }
            Class<?> claimClass = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
            Method method = ds.getClass().getMethod("getClaimAt", Location.class, boolean.class, claimClass);
            Method ownerName = claimClass.getMethod("getOwnerName");

            this.dataStore = ds;
            this.getClaimAtMethod = method;
            this.getOwnerNameMethod = ownerName;
            this.available = true;
            plugin.getLogger().info("Hooked into GriefPrevention (Claim-aware Mob Farm Protection active).");
        } catch (Exception e) {
            this.available = false;
            plugin.getLogger().warning("GriefPrevention detected but reflection hook failed: " + e.getMessage());
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public boolean isInClaim(Location location) {
        return getClaimObject(location) != null;
    }

    public String getClaimOwner(Location location) {
        Object claim = getClaimObject(location);
        if (claim == null) {
            return null;
        }
        try {
            Object owner = getOwnerNameMethod.invoke(claim);
            if (owner != null && !owner.toString().isBlank()) {
                return owner.toString();
            }
        } catch (Exception ignored) {
            // Fall through to unique claim identity fallback
        }
        return "Claim#" + System.identityHashCode(claim);
    }

    private Object getClaimObject(Location location) {
        if (!available || location == null || location.getWorld() == null) {
            return null;
        }
        try {
            return getClaimAtMethod.invoke(dataStore, location, true, null);
        } catch (Exception e) {
            return null;
        }
    }
}
