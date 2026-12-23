package vn.soramc.bloodmoon.util;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Time utility locked to Vietnam timezone (UTC+7 / Asia/Ho_Chi_Minh)
 * so daily caps and logs align with 00:00 Vietnam time on UTC+0 Pterodactyl hosts.
 */
public final class TimeUtil {

    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter DATETIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss dd/MM/yyyy");

    private TimeUtil() {
    }

    public static String todayDateKey() {
        return LocalDate.now(VIETNAM_ZONE).format(DATE_FORMAT);
    }

    public static String nowFormatted() {
        return ZonedDateTime.now(VIETNAM_ZONE).format(DATETIME_FORMAT) + " UTC+7";
    }

    public static String formatInstant(Instant instant) {
        return ZonedDateTime.ofInstant(instant, VIETNAM_ZONE).format(DATETIME_FORMAT);
    }

    public static String formatDurationSeconds(long totalSeconds) {
        long clamped = Math.max(0L, totalSeconds);
        long minutes = clamped / 60L;
        long seconds = clamped % 60L;
        return String.format("%02d:%02d", minutes, seconds);
    }
}
