package com.boarshead.live.api;

@FunctionalInterface
public interface Handler {
    Response handle(Request req) throws Exception;
}
