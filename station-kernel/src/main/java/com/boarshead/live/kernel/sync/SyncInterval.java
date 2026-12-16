package com.boarshead.live.kernel.sync;

import java.util.List;

public final class SyncInterval {

    public static final long DEFAULT_SECONDS = 10;
    public static final long MIN_SECONDS = 5;
    public static final long MAX_SECONDS = 7L * 24 * 3600;
    public static final List<String> UNITS = List.of("seconds", "minutes", "hours");

    private SyncInterval() {
    }

    public static long seconds(String amount, String unit) {
        long n;
        try {
            n = Long.parseLong(amount.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Sync interval must be a whole number");
        }
        long seconds = n > MAX_SECONDS ? Long.MAX_VALUE : n * perUnit(unit);
        if (seconds < MIN_SECONDS) {
            throw new IllegalArgumentException("Sync interval must be at least " + MIN_SECONDS + " seconds");
        }
        if (seconds > MAX_SECONDS) {
            throw new IllegalArgumentException("Sync interval must be at most 7 days");
        }
        return seconds;
    }

    public static String unit(long seconds) {
        return seconds % 3600 == 0 ? "hours" : seconds % 60 == 0 ? "minutes" : "seconds";
    }

    public static long amount(long seconds) {
        return seconds / perUnit(unit(seconds));
    }

    public static String text(long seconds) {
        long n = amount(seconds);
        String unit = unit(seconds);
        return n + " " + (n == 1 ? unit.substring(0, unit.length() - 1) : unit);
    }

    private static long perUnit(String unit) {
        return switch (unit) {
            case "hours" -> 3600;
            case "minutes" -> 60;
            default -> 1;
        };
    }
}
