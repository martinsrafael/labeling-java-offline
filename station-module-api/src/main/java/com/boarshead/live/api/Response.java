package com.boarshead.live.api;

import java.nio.charset.StandardCharsets;
import java.util.Map;

public record Response(int status, String contentType, byte[] body, Map<String, String> headers) {

    public static Response html(String body) {
        return of(200, "text/html; charset=utf-8", body);
    }

    public static Response json(String body) {
        return of(200, "application/json; charset=utf-8", body);
    }

    public static Response redirect(String location) {
        return new Response(303, "text/plain; charset=utf-8", new byte[0], Map.of("Location", location));
    }

    public static Response status(int status, String body) {
        return of(status, "text/plain; charset=utf-8", body);
    }

    private static Response of(int status, String contentType, String body) {
        return new Response(status, contentType, body.getBytes(StandardCharsets.UTF_8), Map.of());
    }
}
