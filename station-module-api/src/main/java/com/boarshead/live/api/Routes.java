package com.boarshead.live.api;

public interface Routes {
    void get(String path, Handler h);

    void post(String path, Handler h);
}
