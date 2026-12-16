package com.boarshead.live.module.pages;

import java.util.LinkedHashMap;
import java.util.Map;

final class Params {

    static final String CUSTOM_PREFIX = "custom.";

    private Params() {
    }

    static String get(Map<String, String> params, String name) {
        if (params == null) {
            return "";
        }
        String v = params.get(name);
        return v == null ? "" : v.strip();
    }

    static Map<String, String> custom(Map<String, String> params) {
        Map<String, String> out = new LinkedHashMap<>();
        if (params != null) {
            params.forEach((k, v) -> {
                if (k.startsWith(CUSTOM_PREFIX)) {
                    out.put(k.substring(CUSTOM_PREFIX.length()), v);
                }
            });
        }
        return out;
    }
}
