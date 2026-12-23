package vn.soramc.bloodmoon.mob;

import org.bukkit.entity.Player;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Coordinates strictly synchronous Totem of Undying bypass and pop tracking for TNT Suicide Bomber detonations.
 * No grace window is kept after the synchronous damage call completes, so unrelated deaths are never affected.
 */
public final class TotemBypassManager {

    private final Set<UUID> activeBypass = ConcurrentHashMap.newKeySet();
    private final Set<UUID> trackingPop = ConcurrentHashMap.newKeySet();
    private final Set<UUID> poppedDuringAction = ConcurrentHashMap.newKeySet();

    public void executeWithTotemBypass(Player player, Runnable damageAction) {
        UUID uuid = player.getUniqueId();
        activeBypass.add(uuid);
        try {
            damageAction.run();
        } finally {
            activeBypass.remove(uuid);
        }
    }

    /**
     * Executes damage without bypassing Totem, returning true if the player's Totem of Undying popped during the action.
     */
    public boolean executeTrackingTotemPop(Player player, Runnable damageAction) {
        UUID uuid = player.getUniqueId();
        poppedDuringAction.remove(uuid);
        trackingPop.add(uuid);
        try {
            damageAction.run();
            return poppedDuringAction.remove(uuid);
        } finally {
            trackingPop.remove(uuid);
            poppedDuringAction.remove(uuid);
        }
    }

    public boolean shouldBypassTotem(UUID playerId) {
        return activeBypass.contains(playerId);
    }

    public void recordTotemPopIfTracked(UUID playerId) {
        if (trackingPop.contains(playerId)) {
            poppedDuringAction.add(playerId);
        }
    }

    public void clear(UUID playerId) {
        activeBypass.remove(playerId);
        trackingPop.remove(playerId);
        poppedDuringAction.remove(playerId);
    }
}
