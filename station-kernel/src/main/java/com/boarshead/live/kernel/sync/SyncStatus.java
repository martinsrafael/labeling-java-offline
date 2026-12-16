package com.boarshead.live.kernel.sync;

public interface SyncStatus {

    SyncStatus NONE = () -> new SyncInfo(null, null, false, null, null);

    SyncInfo info();

    default SyncInfo syncNow() {
        return info();
    }
}
