package com.boarshead.live.server.sync;

import com.boarshead.live.server.data.CatalogRepository;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

@Component
public class SignedSnapshot {

    public record Snapshot(String version, byte[] bytes, String sha256, String signature) {
    }

    private record Kept(Snapshot current, Snapshot previous) {
    }

    private final CatalogRepository repo;
    private final Signer signer;
    private final Map<String, Kept> byUp = new HashMap<>();

    public SignedSnapshot(CatalogRepository repo, Signer signer) {
        this.repo = repo;
        this.signer = signer;
    }

    public synchronized Snapshot current(String up) {
        Kept kept = byUp.get(up);
        if (kept == null || !kept.current().version().equals(repo.snapshotVersion(up))) {
            byte[] bytes = repo.snapshotJson(up).getBytes(StandardCharsets.UTF_8);
            // the data can change between the check above and the read, so the version is taken from the snapshot
            String version = versionOf(bytes);
            Snapshot next = new Snapshot(version, bytes, signer.sha256Hex(bytes), signer.sign(bytes));
            kept = new Kept(next, kept == null ? null : kept.current());
            byUp.put(up, kept);
        }
        return kept.current();
    }

    // A station asks for the version its manifest named; the one before stays available for a poll in flight.
    public synchronized Snapshot get(String up, String version) {
        Snapshot now = current(up);
        Snapshot previous = byUp.get(up).previous();
        return previous != null && previous.version().equals(version) ? previous : now;
    }

    private static String versionOf(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        int start = text.indexOf("\"version\":\"") + 11;
        return text.substring(start, text.indexOf('"', start));
    }
}
