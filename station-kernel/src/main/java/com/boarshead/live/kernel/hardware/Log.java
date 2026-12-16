package com.boarshead.live.kernel.hardware;

import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

final class Log {

    private Log() {
    }

    static void info(String format, Object... args) {
        System.out.println(prefix() + String.format(format, args));
    }

    static void error(String format, Object... args) {
        System.err.println(prefix() + "ERROR " + String.format(format, args));
    }

    private static String prefix() {
        return LocalTime.now().truncatedTo(ChronoUnit.MILLIS) + " [station-kernel] ";
    }
}
