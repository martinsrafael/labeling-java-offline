package com.boarshead.live.kernel.sync;

import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.state.KernelState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class SyncClient implements SyncStatus {

    public static final String CLIENT_SECRET = "poc-live-update-demo";
    public static final String UP_HEADER = "X-Station-Up";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final KernelState state;
    private final DataApplier applier;
    private final KernelOutbox outbox;
    private final Verifier verifier;
    private final ModuleOffer offer;
    private final Path downloads;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private int dataCap = 20 * 1024 * 1024;
    private int moduleCap = 50 * 1024 * 1024;
    private Duration shortTimeout = Duration.ofSeconds(10);
    private Duration longTimeout = Duration.ofSeconds(60);
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sync-deadline");
        t.setDaemon(true);
        return t;
    });
    private final Set<String> recordedRejections = new HashSet<>();
    private String rejectionsFor;
    private volatile SyncInfo info = new SyncInfo(null, null, false, null, null);
    private String offered;
    private ScheduledExecutorService scheduler;
    private volatile Long lastRunNanos;

    public SyncClient(KernelState state, KernelDb db, StationLock lock, Verifier verifier, ModuleOffer offer,
                      Path downloads) {
        this.state = state;
        this.applier = new DataApplier(db, lock);
        this.outbox = new KernelOutbox(db, lock);
        this.verifier = verifier;
        this.offer = offer;
        this.downloads = downloads;
        this.info = new SyncInfo(state.get("data_version"), null, false, null, null);
    }

    void limitsForTest(int data, int module, Duration shortT, Duration longT) {
        this.dataCap = data;
        this.moduleCap = module;
        this.shortTimeout = shortT;
        this.longTimeout = longT;
    }

    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sync-client");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(() -> tick(System.nanoTime()), 0, 1, TimeUnit.SECONDS);
    }

    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    public SyncStatus status() {
        return this;
    }

    @Override
    public SyncInfo info() {
        return info;
    }

    // the setting is read on every tick, so a change on Setup needs no restart
    void tick(long nowNanos) {
        try {
            if (!state.autoSync()) {
                return;
            }
            Long last = lastRunNanos;
            if (last == null || nowNanos - last >= TimeUnit.SECONDS.toNanos(state.syncEverySeconds())) {
                syncNow();
            }
        } catch (RuntimeException e) {
            failed(e.toString());
        }
    }

    @Override
    public synchronized SyncInfo syncNow() {
        run();
        lastRunNanos = System.nanoTime();
        return info;
    }

    private void run() {
        try {
            String base = state.serverUrl();
            String stationId = state.stationId();
            if (base == null || stationId == null || stationId.isBlank()) {
                return;
            }
            dropDataOfAnotherUp();
            if (state.up() == null) {
                failed("Choose this station's UP on the Setup page");
                return;
            }
            base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
            poll(base, stationId);
        } catch (Throwable t) {
            failed(t.toString());
        }
    }

    // runs before any network call, so a station moved to another UP loses the old UP's data even while offline
    private void dropDataOfAnotherUp() {
        String have = state.get("data_version");
        if (have != null && !forThisUp(have)) {
            applier.clear();
            info = new SyncInfo(null, info.syncedAt(), info.online(), info.offlineSince(), info.lastError());
        }
    }

    private boolean forThisUp(String dataVersion) {
        return dataVersion.endsWith("-" + state.up());
    }

    private void poll(String base, String stationId) {
        String error;
        try {
            JsonNode manifest = JSON.readTree(get(base, stationId, "/sync/manifest", dataCap, shortTimeout));
            markOnline();
            String dataError = syncData(base, stationId, manifest.path("data"));
            String moduleError = syncModule(base, stationId, manifest.path("module"));
            String uploadError = upload(base, stationId);
            error = dataError != null ? dataError : moduleError != null ? moduleError : uploadError;
        } catch (OfflineException e) {
            markOffline(e.getCause().toString());
            return;
        } catch (IOException | RuntimeException e) {
            markOnline();
            error = e.toString();
        }
        if (error == null) {
            info = new SyncInfo(info.dataVersion(), Instant.now(), true, null, null);
        } else {
            info = new SyncInfo(info.dataVersion(), info.syncedAt(), true, null, error);
        }
        postStatus(base, stationId, error);
    }

    private String syncData(String base, String stationId, JsonNode entry) throws IOException {
        String version = entry.path("version").asText(null);
        if (version == null || version.equals(state.get("data_version"))) {
            return null;
        }
        if (!forThisUp(version)) {
            return "data rejected: the server offered data for another UP than " + state.up();
        }
        byte[] body = get(base, stationId, "/sync/data?version=" + URLEncoder.encode(version, StandardCharsets.UTF_8),
                dataCap, shortTimeout);
        try {
            verifier.verify(body, entry.path("sha256").asText(null), entry.path("signature").asText(null));
            if (!version.equals(DataApplier.versionOf(body))) {
                throw new VerificationException("snapshot version does not match manifest");
            }
        } catch (VerificationException e) {
            return "data rejected: " + e.getMessage();
        }
        applier.apply(body);
        info = new SyncInfo(version, info.syncedAt(), info.online(), info.offlineSince(), info.lastError());
        return null;
    }

    private String syncModule(String base, String stationId, JsonNode entry) throws IOException {
        if (entry.isMissingNode() || entry.isNull()) {
            return null;
        }
        String version = entry.path("version").asText("");
        long seq = entry.path("releaseSeq").asLong();
        // a name already loaded here is skipped: unpacking it again would overwrite the live module's own folder
        if (seq <= currentReleaseSeq() || state.badVersions().contains(version) || version.equals(offered)
                || version.equals(state.current()) || version.equals(state.previous())) {
            return null;
        }
        String sha = entry.path("sha256").asText("");
        if (!sha.equals(rejectionsFor)) {
            recordedRejections.clear();
            rejectionsFor = sha;
        }
        if (!ModuleManifest.isSafeVersion(version)) {
            reject(version.length() > 64 ? version.substring(0, 64) : version, "invalid version");
            return "module rejected: invalid version";
        }
        byte[] zipBytes = get(base, stationId, "/sync/module/" + URLEncoder.encode(version, StandardCharsets.UTF_8),
                moduleCap, longTimeout);
        Path part = downloads.resolve(version + ".zip.part");
        Path zip = downloads.resolve(version + ".zip");
        try {
            Files.createDirectories(downloads);
            Files.write(part, zipBytes);
        } catch (IOException e) {
            Files.deleteIfExists(part);
            return "module " + version + " write failed: " + e;
        }
        ModuleManifest manifest;
        try {
            verifier.verify(zipBytes, entry.path("sha256").asText(null), entry.path("signature").asText(null));
            manifest = ModuleManifest.fromZip(part);
            if (!version.equals(manifest.version()) || seq != manifest.releaseSeq()) {
                throw new VerificationException("module.json does not match manifest");
            }
        } catch (VerificationException | IOException e) {
            Files.deleteIfExists(part);
            reject(version, e.getMessage());
            return "module " + version + " rejected: " + e.getMessage();
        }
        try {
            Files.move(part, zip, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(part);
            return "module " + version + " move failed: " + e;
        }
        try {
            offer.offer(zip, manifest);
        } catch (RuntimeException e) {
            return "module " + version + " offer failed: " + e;
        } finally {
            Files.deleteIfExists(zip);
        }
        offered = version;
        return null;
    }

    private String upload(String base, String stationId) throws IOException {
        List<KernelOutbox.Item> items = outbox.next(50);
        if (items.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (KernelOutbox.Item item : items) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("kind", item.kind());
            r.put("id", item.id());
            r.put("json", JSON.readTree(item.json()));
            records.add(r);
        }
        HttpRequest req = request(base, stationId, "/sync/outbox", shortTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("records", records)))).build();
        HttpResponse<String> r = send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) {
            return "upload failed: HTTP " + r.statusCode();
        }
        JsonNode answer = JSON.readTree(r.body());
        Set<String> accepted = new HashSet<>();
        answer.path("accepted").forEach(id -> accepted.add(id.asText()));
        Map<String, String> refused = new LinkedHashMap<>();
        answer.path("rejected").forEach(x -> refused.put(x.path("id").asText(), x.path("reason").asText()));
        for (KernelOutbox.Item item : items) {
            if (accepted.contains(item.id())) {
                outbox.sent(item);
            } else if (refused.containsKey(item.id())) {
                outbox.refused(item, refused.get(item.id()));
            }
        }
        outbox.forgetOldSent();
        return refused.isEmpty() ? null : "the server refused " + refused.size() + " upload(s)";
    }

    private HttpRequest.Builder request(String base, String stationId, String path, Duration timeout) {
        return HttpRequest.newBuilder(URI.create(base + path))
                .timeout(timeout)
                .header("X-Client-Id", stationId)
                .header("X-Client-Secret", CLIENT_SECRET)
                .header(UP_HEADER, state.up() == null ? "" : state.up());
    }

    private void reject(String version, String reason) {
        if (recordedRejections.add(version + "|" + reason)) {
            state.recordHistory(version, "rejected", reason);
        }
    }

    private long currentReleaseSeq() {
        String raw = state.get("current_release_seq");
        return raw == null ? 0 : Long.parseLong(raw);
    }

    private byte[] get(String base, String stationId, String path, int cap, Duration timeout) throws IOException {
        HttpRequest req = request(base, stationId, path, timeout).GET().build();
        HttpResponse<InputStream> r = send(req, HttpResponse.BodyHandlers.ofInputStream());
        InputStream in = r.body();
        AtomicBoolean expired = new AtomicBoolean();
        ScheduledFuture<?> kill = watchdog.schedule(() -> {
            expired.set(true);
            try {
                in.close();
            } catch (IOException ignored) {
                // closing only unblocks the reader
            }
        }, timeout.toMillis(), TimeUnit.MILLISECONDS);
        try (in) {
            if (r.statusCode() == 409) {
                // the server explains a missing or unknown UP in plain text
                throw new IOException(new String(readCapped(in, 2048), StandardCharsets.UTF_8));
            }
            if (r.statusCode() != 200) {
                throw new IOException("HTTP " + r.statusCode());
            }
            try {
                return readCapped(in, cap);
            } catch (IOException e) {
                if (expired.get()) {
                    throw new OfflineException(new HttpTimeoutException("body read exceeded " + timeout));
                }
                if (e instanceof SocketException) {
                    throw new OfflineException(e);
                }
                throw e;
            }
        } finally {
            kill.cancel(false);
        }
    }

    private static byte[] readCapped(InputStream in, int cap) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) >= 0) {
            if (out.size() + n > cap) {
                throw new IOException("response exceeds " + cap + " bytes");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private <T> HttpResponse<T> send(HttpRequest req, HttpResponse.BodyHandler<T> handler) throws IOException {
        try {
            return http.send(req, handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } catch (HttpTimeoutException | UnknownHostException | SocketException e) {
            throw new OfflineException(e);
        }
    }

    private static final class OfflineException extends IOException {
        OfflineException(IOException cause) {
            super(cause);
        }
    }

    private void postStatus(String base, String stationId, String error) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("stationId", stationId);
            body.put("up", state.up());
            body.put("waitingToUpload", outbox.waiting());
            body.put("moduleVersion", state.current());
            body.put("lastResult", error == null ? "ok" : error);
            body.put("at", Instant.now().toString());
            HttpRequest req = request(base, stationId, "/sync/status", shortTimeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            send(req, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // best effort
        }
    }

    private void markOnline() {
        info = new SyncInfo(info.dataVersion(), info.syncedAt(), true, null, info.lastError());
    }

    private void markOffline(String error) {
        Instant since = info.offlineSince() != null ? info.offlineSince() : Instant.now();
        info = new SyncInfo(info.dataVersion(), info.syncedAt(), false, since, error);
    }

    private void failed(String error) {
        info = new SyncInfo(info.dataVersion(), info.syncedAt(), info.online(), info.offlineSince(), error);
    }
}
