package com.boarshead.live.kernel.web;

import java.util.Locale;
import java.util.Set;

public final class RequestGuard {

    private static final Set<String> STATE_CHANGING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final Set<String> allowedHosts;
    private final Set<String> allowedOrigins;

    public RequestGuard(int port) {
        this.allowedHosts = Set.of("127.0.0.1:" + port, "localhost:" + port);
        this.allowedOrigins = Set.of("http://127.0.0.1:" + port, "http://localhost:" + port);
    }

    public boolean allows(String method, String host, String origin, String contentType, String contentLength,
                          String transferEncoding) {
        if (host == null || !allowedHosts.contains(host.toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (!STATE_CHANGING.contains(method)) {
            return true;
        }
        if (origin != null && !allowedOrigins.contains(origin.toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (contentType == null) {
            return transferEncoding == null && (contentLength == null || contentLength.trim().equals("0"));
        }
        String mediaType = mediaType(contentType);
        return mediaType.equals("application/json")
                || mediaType.equals("application/x-www-form-urlencoded") && method.equals("POST");
    }

    private static String mediaType(String contentType) {
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).trim().toLowerCase(Locale.ROOT);
    }
}
