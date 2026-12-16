package com.boarshead.live.api;

public interface ModuleContext {
    Routes routes();

    Db db();

    SyncedData data();

    Hardware hardware();

    Outbox outbox();

    long nextSerial();

    String moduleVersion();

    String stationId();

    void reportPrintFailure(String reason);
}
