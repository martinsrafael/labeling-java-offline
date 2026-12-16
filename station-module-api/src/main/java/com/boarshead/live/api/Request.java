package com.boarshead.live.api;

import java.util.Map;

public record Request(
        String method,
        String path,
        Map<String, String> query,
        Map<String, String> form,
        Map<String, String> headers) {
}
