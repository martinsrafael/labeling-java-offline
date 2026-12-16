package com.boarshead.live.api;

public interface StationModule {
    void start(ModuleContext ctx) throws Exception;

    SelfCheckResult selfCheck(ModuleContext ctx);

    void stop();
}
