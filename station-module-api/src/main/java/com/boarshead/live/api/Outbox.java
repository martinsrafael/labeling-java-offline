package com.boarshead.live.api;

public interface Outbox {
    // Queues one JSON object for the server. The kernel sends it and retries until the server confirms.
    // Adding the same kind and id again does nothing, so a repeated call cannot create a duplicate.
    void add(String kind, String id, String json);

    int waiting();
}
