package vn.soramc.bloodmoon.storage;

import java.util.UUID;

/**
 * Thread-safe player Blood Moon statistics model.
 */
public final class PlayerStats {

    private final UUID uuid;
    private String name;
    private int totalKills;
    private int milestoneProgress;
    private int mutantsKilled;
    private double totalMoneyEarned;
    private double dailyMoneyEarned;
    private String dailyDateUtc7;

    public PlayerStats(UUID uuid, String name, int totalKills, int milestoneProgress,
                       int mutantsKilled, double totalMoneyEarned, double dailyMoneyEarned, String dailyDateUtc7) {
        this.uuid = uuid;
        this.name = name;
        this.totalKills = totalKills;
        this.milestoneProgress = milestoneProgress;
        this.mutantsKilled = mutantsKilled;
        this.totalMoneyEarned = totalMoneyEarned;
        this.dailyMoneyEarned = dailyMoneyEarned;
        this.dailyDateUtc7 = dailyDateUtc7;
    }

    public UUID getUuid() {
        return uuid;
    }

    public synchronized String getName() {
        return name;
    }

    public synchronized void setName(String name) {
        if (name != null && !name.isBlank()) {
            this.name = name;
        }
    }

    public synchronized int getTotalKills() {
        return totalKills;
    }

    public synchronized int getMilestoneProgress() {
        return milestoneProgress;
    }

    public synchronized int getMutantsKilled() {
        return mutantsKilled;
    }

    public synchronized double getTotalMoneyEarned() {
        return totalMoneyEarned;
    }

    public synchronized double getDailyMoneyEarned(String todayUtc7) {
        rollDailyIfNeeded(todayUtc7);
        return dailyMoneyEarned;
    }

    public synchronized String getDailyDateUtc7() {
        return dailyDateUtc7;
    }

    /**
     * Records a Blood Moon kill and returns how many times the kill milestone was reached.
     */
    public synchronized int recordKill(String playerName, boolean mutant, int killsRequired) {
        setName(playerName);
        this.totalKills++;
        if (mutant) {
            this.mutantsKilled++;
        }
        this.milestoneProgress++;
        int milestones = 0;
        if (killsRequired > 0) {
            while (this.milestoneProgress >= killsRequired) {
                this.milestoneProgress -= killsRequired;
                milestones++;
            }
        }
        return milestones;
    }

    public synchronized void recordMoneyEarned(double amount, String todayUtc7) {
        rollDailyIfNeeded(todayUtc7);
        this.totalMoneyEarned += amount;
        this.dailyMoneyEarned += amount;
    }

    private void rollDailyIfNeeded(String todayUtc7) {
        if (dailyDateUtc7 == null || !dailyDateUtc7.equals(todayUtc7)) {
            this.dailyDateUtc7 = todayUtc7;
            this.dailyMoneyEarned = 0.0;
        }
    }

    public synchronized Snapshot snapshot(String todayUtc7) {
        rollDailyIfNeeded(todayUtc7);
        return new Snapshot(uuid, name, totalKills, milestoneProgress, mutantsKilled, totalMoneyEarned, dailyMoneyEarned, dailyDateUtc7);
    }

    public record Snapshot(
            UUID uuid,
            String name,
            int totalKills,
            int milestoneProgress,
            int mutantsKilled,
            double totalMoneyEarned,
            double dailyMoneyEarned,
            String dailyDateUtc7
    ) {
    }
}
