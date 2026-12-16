package com.boarshead.live.kernel.sync;

import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.db.StationLock;
import com.boarshead.live.kernel.state.KernelState;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncClientTest {

    @TempDir
    Path dir;

    KeyPair keys;
    HttpServer server;
    KernelState state;
    KernelDb db;
    SyncClient client;
    final List<ModuleManifest> offers = new ArrayList<>();
    final List<String> requests = new CopyOnWriteArrayList<>();
    final List<String> statusPosts = new CopyOnWriteArrayList<>();

    byte[] data;
    String dataVersion;
    String dataSignature;
    String moduleVersion;
    long moduleSeq;
    byte[] moduleZip;
    String moduleSignature;
    String moduleSha;
    String moduleUrl;
    boolean stallModule;
    int moduleStatus = 200;
    final java.util.List<String> upHeaders = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        setData("d1-VILLARICA", "[{\"id\":\"1\",\"name\":\"A\"}]");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sync/manifest", ex -> {
            requests.add("manifest");
            upHeaders.add(String.valueOf(ex.getRequestHeaders().getFirst(SyncClient.UP_HEADER)));
            byte[] body = manifestJson().getBytes(StandardCharsets.UTF_8);
            respond(ex, 200, body);
        });
        server.createContext("/sync/data", ex -> {
            requests.add("data?" + ex.getRequestURI().getQuery());
            upHeaders.add(String.valueOf(ex.getRequestHeaders().getFirst(SyncClient.UP_HEADER)));
            respond(ex, 200, data);
        });
        server.createContext("/sync/module/", ex -> {
            requests.add("module");
            if (stallModule) {
                ex.sendResponseHeaders(200, 1000);
                ex.getResponseBody().flush();
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                ex.close();
                return;
            }
            respond(ex, moduleStatus, moduleZip);
        });
        server.createContext("/sync/status", ex -> {
            statusPosts.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(ex, 204, new byte[0]);
        });
        server.start();
        db = KernelDb.open(dir.resolve("k.db"));
        state = new KernelState(db);
        state.setStationId("st-1");
        state.setUp("VILLARICA");
        state.setServerUrl("http://127.0.0.1:" + server.getAddress().getPort());
        client = newClient();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    SyncClient newClient() {
        return new SyncClient(state, db, new StationLock(), new Verifier(keys.getPublic()),
                (zip, m) -> offers.add(m), dir.resolve("downloads"));
    }

    @Test
    void dataChange_replacesTables() throws Exception {
        client.syncNow();
        assertEquals("d1-VILLARICA", state.get("data_version"));
        assertEquals(1L, count("items"));
        assertEquals("d1-VILLARICA", client.info().dataVersion());
        assertTrue(client.info().online());
        assertNotNull(client.info().syncedAt());
        assertTrue(requests.contains("data?version=d1-VILLARICA"));

        setData("d2-VILLARICA", "[{\"id\":\"2\",\"name\":\"B\"},{\"id\":\"3\",\"name\":\"C\"}]");
        client.syncNow();
        assertEquals("d2-VILLARICA", state.get("data_version"));
        assertEquals(2L, count("items"));
        assertEquals(1L, count("groups"));
        assertEquals(1L, count("sites"));
        assertEquals("ok", lastStatusResult());
    }

    @Test
    void everyDataRequest_carriesTheStationsUp() {
        client.syncNow();
        assertEquals(java.util.List.of("VILLARICA", "VILLARICA"), upHeaders);
        assertTrue(statusPosts.getLast().contains("\"up\":\"VILLARICA\""));
    }

    @Test
    void timer_syncsOnlyWhenTheIntervalHasPassed() {
        state.setSyncEverySeconds(5 * 3600);
        long now = System.nanoTime();
        client.tick(now);
        int afterFirst = requests.size();
        assertTrue(afterFirst > 0);
        client.tick(now + java.util.concurrent.TimeUnit.HOURS.toNanos(4));
        assertEquals(afterFirst, requests.size());
        client.tick(System.nanoTime() + java.util.concurrent.TimeUnit.HOURS.toNanos(5));
        assertTrue(requests.size() > afterFirst);
    }

    @Test
    void autoSyncOff_timerDoesNothing_butSyncNowWorks() {
        state.setAutoSync(false);
        client.tick(System.nanoTime());
        assertTrue(requests.isEmpty());
        client.syncNow();
        assertEquals("d1-VILLARICA", state.get("data_version"));
    }

    @Test
    void noUp_asksNothingFromTheServer() {
        state.setUp("");
        client.syncNow();
        assertTrue(requests.isEmpty());
        assertNull(state.get("data_version"));
        assertTrue(client.info().lastError().contains("UP"));
    }

    @Test
    void upCleared_dropsTheData() {
        client.syncNow();
        assertEquals(1L, count("items"));
        state.setUp("");
        client.syncNow();
        assertEquals(0L, count("items"));
        assertNull(state.get("data_version"));
    }

    @Test
    void dataForAnotherUp_isRejected() throws Exception {
        setData("d1-DELPHOS", "[{\"id\":\"9\",\"name\":\"Z\"}]");
        client.syncNow();
        assertNull(state.get("data_version"));
        assertFalse(requests.stream().anyMatch(r -> r.startsWith("data")));
        assertTrue(client.info().lastError().contains("another UP"));
    }

    @Test
    void upChanged_dropsOldDataEvenOffline_thenLoadsTheNewUp() throws Exception {
        client.syncNow();
        assertEquals(1L, count("items"));
        state.setUp("DELPHOS");
        server.stop(0);
        client.syncNow();
        assertEquals(0L, count("items"));
        assertNull(state.get("data_version"));
        assertNull(client.info().dataVersion());
    }

    @Test
    void upChanged_loadsTheNewUpsData() throws Exception {
        client.syncNow();
        state.setUp("DELPHOS");
        setData("d1-DELPHOS", "[{\"id\":\"7\",\"name\":\"X\"},{\"id\":\"8\",\"name\":\"Y\"}]");
        client.syncNow();
        assertEquals("d1-DELPHOS", state.get("data_version"));
        assertEquals(2L, count("items"));
        assertEquals("DELPHOS", upHeaders.getLast());
    }

    @Test
    void badSignature_keepsOldData_andRecordsError() throws Exception {
        client.syncNow();
        setData("d2-VILLARICA", "[]");
        dataSignature = Base64.getEncoder().encodeToString(new byte[64]);
        client.syncNow();
        assertEquals("d1-VILLARICA", state.get("data_version"));
        assertEquals(1L, count("items"));
        assertNotNull(client.info().lastError());
        assertTrue(client.info().online());
    }

    @Test
    void serverDown_marksOffline_keepsData() throws Exception {
        client.syncNow();
        server.stop(0);
        client.syncNow();
        SyncInfo info = client.info();
        assertFalse(info.online());
        assertNotNull(info.offlineSince());
        assertEquals("d1-VILLARICA", info.dataVersion());
        assertEquals(1L, count("items"));
        assertTrue(Files.exists(dir.resolve("k.db")));
    }

    @Test
    void lowerReleaseSeq_isIgnored() throws Exception {
        state.put("current_release_seq", "4");
        setModule("v2", 4);
        client.syncNow();
        setModule("v1", 1);
        client.syncNow();
        assertTrue(offers.isEmpty());
        assertFalse(requests.contains("module"));
    }

    @Test
    void newerModule_isOfferedOnce() throws Exception {
        setModule("v1", 1);
        client.syncNow();
        client.syncNow();
        assertEquals(1, offers.size());
        assertEquals("v1", offers.get(0).version());
        assertEquals(1, offers.get(0).releaseSeq());
        assertFalse(Files.exists(dir.resolve("downloads/v1.zip")), "the zip is unpacked by then");
    }

    @Test
    void republishedNameOfTheLiveOrPreviousModule_isNotDownloaded() throws Exception {
        state.put("current", "v2");
        state.put("previous", "v1");
        state.put("current_release_seq", "4");
        setModule("v2", 9);
        client.syncNow();
        setModule("v1", 10);
        client.syncNow();
        assertFalse(requests.contains("module"));
        assertTrue(offers.isEmpty());
    }

    @Test
    void badVersion_isNeverDownloadedAgain() throws Exception {
        state.addBadVersion("v3");
        setModule("v3", 5);
        client.syncNow();
        client.syncNow();
        assertFalse(requests.contains("module"));
        assertTrue(offers.isEmpty());
    }

    @Test
    void tamperedModule_isDeletedRecordedAndRetried() throws Exception {
        setModule("v2", 4);
        String good = moduleSignature;
        moduleSignature = Base64.getEncoder().encodeToString(new byte[64]);
        client.syncNow();
        client.syncNow();
        assertTrue(offers.isEmpty());
        assertFalse(Files.exists(dir.resolve("downloads/v2.zip")));
        assertFalse(Files.exists(dir.resolve("downloads/v2.zip.part")));
        assertEquals(2L, requests.stream().filter("module"::equals).count());
        assertFalse(state.badVersions().contains("v2"));
        assertTrue(rejectedRows("v2") >= 1);
        assertTrue(client.info().online());

        moduleSignature = good;
        client.syncNow();
        assertEquals(1, offers.size());
        assertFalse(Files.exists(dir.resolve("downloads/v2.zip")));
        assertFalse(Files.exists(dir.resolve("downloads/v2.zip.part")));
    }

    @Test
    void hostileVersion_isRejectedWithoutDownload() throws Exception {
        setModule("v2", 4);
        moduleVersion = "../../evil";
        client.syncNow();
        assertFalse(requests.contains("module"));
        assertTrue(offers.isEmpty());
        assertTrue(rejectedRows("../../evil") >= 1);
        try (var files = Files.walk(dir)) {
            assertTrue(files.noneMatch(f -> f.toString().endsWith(".zip") || f.toString().endsWith(".part")));
        }
    }

    @Test
    void dotVersions_areRejectedWithoutDownload() throws Exception {
        for (String hostile : new String[] {"..", ".", ".hidden", "a..b"}) {
            setModule("v2", 4);
            moduleVersion = hostile;
            client.syncNow();
            assertTrue(rejectedRows(hostile) >= 1, hostile);
        }
        assertFalse(requests.contains("module"));
        assertTrue(offers.isEmpty());
    }

    @Test
    void moduleJsonMismatch_isRejected() throws Exception {
        setModule("v2", 4);
        moduleVersion = "v9";
        client.syncNow();
        assertTrue(offers.isEmpty());
        assertFalse(Files.exists(dir.resolve("downloads/v9.zip")));
        assertFalse(Files.exists(dir.resolve("downloads/v9.zip.part")));
        assertTrue(rejectedRows("v9") >= 1);

        setModule("v2", 4);
        moduleSeq = 99;
        client.syncNow();
        assertTrue(offers.isEmpty());
    }

    @Test
    void manifestUrl_isIgnored() throws Exception {
        setModule("v2", 4);
        moduleUrl = "http://127.0.0.1:1/elsewhere";
        client.syncNow();
        assertEquals(1, offers.size());
        assertTrue(requests.contains("module"));
    }

    @Test
    void declinedOffer_isRetriedNextPoll() throws Exception {
        setModule("v2", 4);
        boolean[] fail = {true};
        SyncClient c = new SyncClient(state, db, new StationLock(), new Verifier(keys.getPublic()),
                (zip, m) -> {
                    if (fail[0]) {
                        throw new IllegalStateException("busy");
                    }
                    offers.add(m);
                }, dir.resolve("downloads"));
        c.syncNow();
        assertTrue(offers.isEmpty());
        fail[0] = false;
        c.syncNow();
        assertEquals(1, offers.size());
    }

    @Test
    void httpErrorOnModule_keepsOnlineWithLastError() throws Exception {
        setModule("v2", 4);
        moduleStatus = 404;
        client.syncNow();
        assertTrue(client.info().online());
        assertNull(client.info().offlineSince());
        assertNotNull(client.info().lastError());
        assertEquals("d1-VILLARICA", state.get("data_version"));
    }

    @Test
    void serverUrlSavedLater_isPickedUpWithoutRestart() throws Exception {
        String url = state.serverUrl();
        state.setServerUrl(null);
        client.syncNow();
        assertTrue(requests.isEmpty());
        state.setServerUrl(url);
        client.syncNow();
        assertEquals("d1-VILLARICA", state.get("data_version"));
    }

    @Test
    void stalledBody_returnsWithinDeadline_andMarksOffline() throws Exception {
        setModule("v2", 4);
        stallModule = true;
        client.limitsForTest(1 << 20, 1 << 20, java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(1));
        long t0 = System.nanoTime();
        client.syncNow();
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 3500);
        assertFalse(client.info().online());
        assertTrue(offers.isEmpty());
    }

    @Test
    void oversizeBody_isRejectedAndStaysOnline() throws Exception {
        setModule("v2", 4);
        client.limitsForTest(1 << 20, 10, java.time.Duration.ofSeconds(10), java.time.Duration.ofSeconds(10));
        client.syncNow();
        assertTrue(offers.isEmpty());
        assertTrue(client.info().online());
        assertTrue(client.info().lastError().contains("exceeds"));
        assertFalse(Files.exists(dir.resolve("downloads/v2.zip")));
    }

    @Test
    void repeatedRejection_writesOneHistoryRow() throws Exception {
        setModule("v2", 4);
        moduleSignature = Base64.getEncoder().encodeToString(new byte[64]);
        client.syncNow();
        client.syncNow();
        client.syncNow();
        assertEquals(1L, rejectedRows("v2"));
    }

    @Test
    void noServerUrl_doesNothing() {
        state.setServerUrl(null);
        client.syncNow();
        assertTrue(requests.isEmpty());
        assertNull(client.info().offlineSince());
    }

    @Test
    void embeddedKeyLoads() {
        assertNotNull(Verifier.embedded());
    }

    private long rejectedRows(String version) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT COUNT(*) FROM module_history WHERE version=? AND event='rejected'")) {
                ps.setString(1, version);
                try (var rs = ps.executeQuery()) {
                    return rs.getLong(1);
                }
            }
        });
    }

    private String lastStatusResult() {
        return statusPosts.get(statusPosts.size() - 1).contains("\"lastResult\":\"ok\"") ? "ok" : "other";
    }

    private long count(String table) {
        return db.read(c -> {
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT COUNT(*) FROM synced_" + table)) {
                return rs.getLong(1);
            }
        });
    }

    private void setData(String version, String items) throws Exception {
        StringBuilder rows = new StringBuilder();
        for (var item : new com.fasterxml.jackson.databind.ObjectMapper().readTree(items)) {
            rows.append(rows.isEmpty() ? "" : ",").append("{\"key\":\"").append(item.get("id").asText())
                    .append("\",\"json\":").append(item).append('}');
        }
        String json = "{\"version\":\"" + version + "\",\"tables\":[{\"name\":\"items\",\"rows\":[" + rows
                + "]},{\"name\":\"groups\",\"rows\":[{\"key\":\"G1\",\"json\":{\"id\":\"G1\"}}]},"
                + "{\"name\":\"sites\",\"rows\":[{\"key\":\"S1\",\"json\":{\"id\":\"S1\"}}]}]}";
        data = json.getBytes(StandardCharsets.UTF_8);
        dataVersion = version;
        dataSignature = sign(data);
    }

    private void setModule(String version, long seq) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("module.json"));
            zip.write(("{\"version\":\"" + version + "\",\"releaseSeq\":" + seq
                    + ",\"mainClass\":\"x.Main\",\"apiVersion\":\"1\",\"features\":{\"history\":true}}")
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        moduleZip = out.toByteArray();
        moduleVersion = version;
        moduleSeq = seq;
        moduleSha = sha(moduleZip);
        moduleSignature = sign(moduleZip);
    }

    private String manifestJson() {
        String module = moduleZip == null ? "null"
                : "{\"version\":\"" + moduleVersion + "\",\"releaseSeq\":" + moduleSeq + ",\"sha256\":\"" + moduleSha
                + "\",\"signature\":\"" + moduleSignature + "\",\"url\":\"" + (moduleUrl != null ? moduleUrl : "/sync/module/" + moduleVersion) + "\"}";
        return "{\"data\":{\"version\":\"" + dataVersion + "\",\"sha256\":\"" + sha(data) + "\",\"signature\":\""
                + dataSignature + "\"},\"module\":" + module + "}";
    }

    private String sign(byte[] bytes) throws Exception {
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(keys.getPrivate());
        s.update(MessageDigest.getInstance("SHA-256").digest(bytes));
        return Base64.getEncoder().encodeToString(s.sign());
    }

    private static String sha(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, int code, byte[] body) throws IOException {
        ex.sendResponseHeaders(code, code == 204 ? -1 : body.length);
        if (code != 204) {
            ex.getResponseBody().write(body);
        }
        ex.close();
    }
}
