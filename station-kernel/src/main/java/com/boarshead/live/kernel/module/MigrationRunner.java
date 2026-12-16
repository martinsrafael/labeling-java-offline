package com.boarshead.live.kernel.module;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

public final class MigrationRunner {

    private static final String M_TABLE = "(?:\"m_\\w+\"|m_\\w+)(?![\\w.\"])";
    private static final List<Pattern> ALLOWED = List.of(
            allow("CREATE TABLE (?:IF NOT EXISTS )?" + M_TABLE),
            allow("CREATE (?:UNIQUE )?INDEX (?:IF NOT EXISTS )?\"?\\w+\"? ON " + M_TABLE),
            allow("ALTER TABLE " + M_TABLE + " ADD "),
            allow("DROP TABLE (?:IF EXISTS )?" + M_TABLE + "$"),
            allow("INSERT (?:OR \\w+ )?INTO " + M_TABLE),
            allow("UPDATE (?:OR \\w+ )?" + M_TABLE),
            allow("DELETE FROM " + M_TABLE));

    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\b(?:REFERENCES|ATTACH|PRAGMA|TRIGGER|VIEW)\\b|\\bAS\\s+SELECT\\b"
                    + "|\\b(?:kernel_state|kernel_outbox|module_migrations|module_history)\\b",
            Pattern.CASE_INSENSITIVE);

    private MigrationRunner() {
    }

    public static void run(Connection c, String version, List<Path> files) throws SQLException {
        for (Path file : files) {
            String name = file.getFileName().toString();
            byte[] bytes = read(file);
            String checksum = sha256(bytes);
            String applied = appliedChecksum(c, name);
            if (checksum.equals(applied)) {
                continue;
            }
            if (applied != null) {
                throw new RejectedRelease("migration " + name + " was already applied with a different checksum");
            }
            List<String> statements = split(new String(bytes, StandardCharsets.UTF_8));
            for (String sql : statements) {
                if (!allowed(sql)) {
                    throw new RejectedRelease("statement not allowed in " + name + ": " + sql);
                }
            }
            try (Statement st = c.createStatement()) {
                for (String sql : statements) {
                    st.execute(sql);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO module_migrations(version, file, checksum, applied_at) VALUES(?, ?, ?, ?)")) {
                ps.setString(1, version);
                ps.setString(2, name);
                ps.setString(3, checksum);
                ps.setString(4, Instant.now().toString());
                ps.executeUpdate();
            }
        }
    }

    static boolean allowed(String sql) {
        String normalized = sql.strip().replaceAll("\\s+", " ");
        return !FORBIDDEN.matcher(normalized).find() && ALLOWED.stream().anyMatch(p -> p.matcher(normalized).lookingAt());
    }

    static List<String> split(String script) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int i = 0;
        while (i < script.length()) {
            char ch = script.charAt(i);
            if (ch == '-' && script.startsWith("--", i)) {
                int end = script.indexOf('\n', i);
                i = end < 0 ? script.length() : end;
                current.append(' ');
            } else if (ch == '/' && script.startsWith("/*", i)) {
                int end = script.indexOf("*/", i + 2);
                i = end < 0 ? script.length() : end + 2;
                current.append(' ');
            } else if (ch == '\'' || ch == '"' || ch == '`' || ch == '[') {
                char close = ch == '[' ? ']' : ch;
                int end = script.indexOf(close, i + 1);
                end = end < 0 ? script.length() - 1 : end;
                current.append(script, i, end + 1);
                i = end + 1;
            } else if (ch == ';') {
                add(out, current);
                i++;
            } else {
                current.append(ch);
                i++;
            }
        }
        add(out, current);
        return out;
    }

    private static void add(List<String> out, StringBuilder current) {
        String sql = current.toString().strip();
        if (!sql.isEmpty()) {
            out.add(sql);
        }
        current.setLength(0);
    }

    private static String appliedChecksum(Connection c, String file) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT checksum FROM module_migrations WHERE file = ? LIMIT 1")) {
            ps.setString(1, file);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static Pattern allow(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
