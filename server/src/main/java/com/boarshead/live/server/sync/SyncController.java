package com.boarshead.live.server.sync;

import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.data.StationRecords;
import com.boarshead.live.server.labels.Plant;
import com.boarshead.live.server.releases.ReleaseCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.boarshead.live.server.releases.ReleaseInfo;
import com.boarshead.live.server.releases.StationStatusStore;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/sync")
public class SyncController {

    public static final String UP_HEADER = "X-Station-Up";
    private static final Pattern KIND = Pattern.compile("[a-z][a-z0-9_]{0,31}");

    public record StatusReport(String stationId, String up, String moduleVersion, String lastResult,
                               Integer waitingToUpload, String at) {
    }

    public record OutboxRecord(String kind, String id, JsonNode json) {
    }

    public record OutboxBatch(List<OutboxRecord> records) {
    }

    static final class UnknownUp extends RuntimeException {
        UnknownUp(String message) {
            super(message);
        }
    }

    private final ReleaseCatalog releases;
    private final StationStatusStore stations;
    private final Signer signer;
    private final SignedSnapshot snapshots;
    private final CatalogRepository repo;
    private final StationRecords records;

    public SyncController(ReleaseCatalog releases, StationStatusStore stations, Signer signer, SignedSnapshot snapshots,
                          CatalogRepository repo, StationRecords records) {
        this.snapshots = snapshots;
        this.releases = releases;
        this.stations = stations;
        this.signer = signer;
        this.repo = repo;
        this.records = records;
    }

    @ExceptionHandler(UnknownUp.class)
    public ResponseEntity<String> unknownUp(UnknownUp e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.TEXT_PLAIN).body(e.getMessage());
    }

    @GetMapping("/ups")
    public List<Plant> ups() {
        return repo.plants();
    }

    @GetMapping("/manifest")
    public Map<String, Object> manifest(@RequestHeader(value = UP_HEADER, required = false) String up) {
        SignedSnapshot.Snapshot data = snapshots.current(known(up));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("data", Map.of("version", data.version(),
                "sha256", data.sha256(), "signature", data.signature()));
        out.put("module", releases.published().map(this::moduleEntry).orElse(null));
        return out;
    }

    @GetMapping(value = "/data", produces = MediaType.APPLICATION_JSON_VALUE)
    public byte[] data(@RequestHeader(value = UP_HEADER, required = false) String up,
                       @RequestParam(required = false) String version) {
        return snapshots.get(known(up), version).bytes();
    }

    @GetMapping(value = "/module/{version}", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public byte[] module(@PathVariable String version) {
        return bytes(releases.find(version).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @PostMapping("/status")
    public ResponseEntity<Void> status(@RequestBody StatusReport report) {
        if (report.stationId() == null || report.stationId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "stationId is required");
        }
        stations.record(report.stationId(), report.up(), report.moduleVersion(), report.lastResult(),
                report.waitingToUpload() == null ? 0 : report.waitingToUpload());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/outbox")
    public Map<String, Object> outbox(@RequestHeader("X-Client-Id") String station,
                                      @RequestHeader(value = UP_HEADER, required = false) String up,
                                      @RequestBody OutboxBatch batch) {
        List<String> accepted = new ArrayList<>();
        List<Map<String, String>> rejected = new ArrayList<>();
        for (OutboxRecord r : batch.records() == null ? List.<OutboxRecord>of() : batch.records()) {
            String id = r.id() == null ? "" : r.id();
            if (r.kind() == null || !KIND.matcher(r.kind()).matches() || id.isBlank() || id.length() > 64
                    || r.json() == null || !r.json().isObject()) {
                rejected.add(Map.of("id", id, "reason", "a record needs a kind, an id and a JSON object"));
                continue;
            }
            records.store(r.kind(), id, station, up, r.json().toString());
            accepted.add(id);
        }
        return Map.of("accepted", accepted, "rejected", rejected);
    }

    private String known(String up) {
        if (up == null || up.isBlank()) {
            throw new UnknownUp("This station has no UP. Choose one on its Setup page.");
        }
        if (repo.plant(up).isEmpty()) {
            throw new UnknownUp("The server does not know UP " + up + ". Choose another on the Setup page.");
        }
        return up;
    }

    private Map<String, Object> moduleEntry(ReleaseInfo r) {
        byte[] zip = bytes(r);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", r.version());
        m.put("releaseSeq", r.releaseSeq());
        m.put("sha256", signer.sha256Hex(zip));
        m.put("signature", signer.sign(zip));
        m.put("url", "/sync/module/" + r.version());
        return m;
    }

    private byte[] bytes(ReleaseInfo r) {
        try {
            return Files.readAllBytes(r.file());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
