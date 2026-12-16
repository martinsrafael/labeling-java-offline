package com.boarshead.live.kernel.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public record ModuleManifest(String version, long releaseSeq, String mainClass, String apiVersion,
                             Map<String, Object> features) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern SAFE_VERSION =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");

    // The version becomes a folder name under modules/ and downloads/, so "." and ".." must never pass.
    public static boolean isSafeVersion(String version) {
        return version != null && SAFE_VERSION.matcher(version).matches() && !version.contains("..");
    }

    public static ModuleManifest fromZip(Path zip) throws IOException {
        try (ZipFile file = new ZipFile(zip.toFile())) {
            ZipEntry entry = file.getEntry("module.json");
            if (entry == null) {
                throw new IOException("module.json missing");
            }
            try (InputStream in = file.getInputStream(entry)) {
                return parse(in);
            }
        }
    }

    public static ModuleManifest fromFile(Path moduleJson) throws IOException {
        try (InputStream in = java.nio.file.Files.newInputStream(moduleJson)) {
            return parse(in);
        }
    }

    private static ModuleManifest parse(InputStream in) throws IOException {
        JsonNode n = JSON.readTree(in);
        return new ModuleManifest(text(n, "version"), n.path("releaseSeq").asLong(),
                text(n, "mainClass"), text(n, "apiVersion"),
                n.has("features")
                        ? JSON.convertValue(n.get("features"), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { })
                        : Map.of());
    }

    private static String text(JsonNode n, String field) throws IOException {
        JsonNode v = n.get(field);
        if (v == null || v.isNull()) {
            throw new IOException("module.json lacks " + field);
        }
        return v.asText();
    }
}
