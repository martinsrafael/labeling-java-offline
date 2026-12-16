package com.boarshead.live.api;

import java.time.Instant;

public record ScaleReading(String weight, String unit, boolean stable, String status, Instant at) {
}
