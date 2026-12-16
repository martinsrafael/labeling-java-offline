package com.boarshead.live.kernel.sync;

import java.time.Instant;

public record SyncInfo(String dataVersion, Instant syncedAt, boolean online, Instant offlineSince, String lastError) {

    public SyncInfo(String dataVersion, Instant syncedAt, boolean online, Instant offlineSince) {
        this(dataVersion, syncedAt, online, offlineSince, null);
    }
}
