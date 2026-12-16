package com.boarshead.live.module;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

public record Features(boolean history, String fault, boolean allergens, boolean pallets) {

    public static final String RESOURCE = "module/module.json";

    public static Features parse(String moduleJson) {
        try {
            JsonNode f = new ObjectMapper().readTree(moduleJson).path("features");
            return new Features(f.path("history").asBoolean(false), f.path("fault").asText("none"),
                    f.path("allergens").asBoolean(false), f.path("pallets").asBoolean(false));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Features load(ClassLoader loader) {
        try (InputStream in = loader.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " is missing from the module jar");
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean renderFault() {
        return "render".equals(fault);
    }

    public boolean printFault() {
        return "print".equals(fault);
    }
}
