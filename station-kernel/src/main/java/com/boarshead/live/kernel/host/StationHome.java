package com.boarshead.live.kernel.host;

import java.nio.file.Path;

public final class StationHome {

    private StationHome() {
    }

    public static Path path() {
        String home = System.getProperty("station.home");
        return (home == null || home.isBlank() ? Path.of("") : Path.of(home)).toAbsolutePath().normalize();
    }
}
