package com.boarshead.live.kernel;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.hardware.HardwareControl;
import com.boarshead.live.server.ServerApplication;
import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.labels.Product;
import com.boarshead.live.server.releases.ReleaseCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndToEndIT {

    private static final Path BUILT = Path.of("..", "server", "releases");
    private static final List<String> RELEASES = List.of("v1", "v2-bad-check", "v2-bad-runtime", "v2", "v3", "v4");
    private static final Map<String, String> PRINT_FORM = Map.of("product", "52000", "label", "BX01",
            "plant", "VILLARICA", "lot", "261208");

    @TempDir
    static Path tmp;

    static ConfigurableApplicationContext server;
    static ReleaseCatalog catalog;
    static CatalogRepository products;
    static StepClock clock = new StepClock(Instant.parse("2026-12-08T12:00:00Z"));
    static FakeHardware hardware = new FakeHardware();
    static KernelApp station;
    static HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void start() throws Exception {
        Path releases = Files.createDirectories(tmp.resolve("releases"));
        for (String r : RELEASES) {
            Path zip = BUILT.resolve(r + ".zip");
            if (!Files.isRegularFile(zip)) {
                throw new IllegalStateException(zip.toAbsolutePath().normalize()
                        + " is missing; run scripts/build-releases.sh before mvn verify");
            }
            Files.copy(zip, releases.resolve(r + ".zip"));
        }
        server = new SpringApplicationBuilder(ServerApplication.class).run(
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--spring.main.banner-mode=off",
                "--logging.level.root=WARN",
                "--app.db=" + tmp.resolve("server-data.db"),
                "--app.releases=" + releases,
                "--app.signing.private-key=" + Path.of("..", "server", "keys", "ed25519-private-key.pem").toAbsolutePath());
        catalog = server.getBean(ReleaseCatalog.class);
        products = server.getBean(CatalogRepository.class);
        String serverUrl = "http://127.0.0.1:" + server.getEnvironment().getProperty("local.server.port");

        Path home = Files.createDirectories(tmp.resolve("station"));
        station = new KernelApp(home.resolve("kernel.db"), hardware, HardwareControl.NONE, () -> false, clock,
                Runnable::run, Runnable::run, 0);
        station.state.setServerUrl(serverUrl);
        station.state.setStationId("7");
        station.state.setUp("VILLARICA");
        station.updater.restore();
    }

    @AfterAll
    static void stop() {
        if (station != null) {
            station.close();
        }
        if (server != null) {
            server.close();
        }
    }

    @Test
    void releaseTable_inOrder() throws Exception {
        deliver("v1");
        assertEquals("v1", live());
        assertTrue(get("/").body().contains("content=\"v1\""));
        passProbation();

        deliver("v2-bad-check");
        assertEquals("v1", live());
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE version = 'v2-bad-check' AND event = 'rejected'"));
        assertFalse(tableExists("m_print_history"));

        deliver("v2-bad-runtime");
        assertEquals("v2-bad-runtime", live());
        for (int i = 0; i < 5; i++) {
            assertEquals(500, postPrint().statusCode());
        }
        station.updater.tick();
        assertEquals("v1", live());
        assertEquals(1, count("SELECT count(*) FROM module_history WHERE version = 'v2-bad-runtime' AND event = 'rolled_back'"));
        assertTrue(tableExists("m_print_history"));
        assertTrue(hardware.printed.isEmpty());

        deliver("v2");
        assertEquals("v2", live());
        assertEquals(200, get("/history").statusCode());
        assertPrinted(true);
        assertEquals(1, hardware.printed.size());
        assertEquals(1, count("SELECT count(*) FROM m_print_history"));
        passProbation();

        deliver("v3");
        assertEquals("v3", live());
        HttpResponse<String> history = get("/history");
        assertEquals(303, history.statusCode());
        assertEquals("/", history.headers().firstValue("Location").orElse(""));
        assertFalse(get("/").body().contains("href=\"/history\""));
        assertTrue(tableExists("m_print_history"));
        passProbation();

        deliver("v4");
        assertEquals("v4", live());
        assertFalse(tableExists("m_print_history"));
        passProbation();
        var loaders = new ObjectMapper().readTree(get("/support/status.json?gc=1").body());
        assertEquals(4, loaders.path("retiredLoaders").asInt());
        assertTrue(loaders.path("retiredLoadersAlive").asInt() <= 1, loaders.toString());

        Product turkey = products.product("52000").orElseThrow();
        products.saveProduct(new Product(turkey.epn(), "E2E EDITED TURKEY", turkey.gtin(), turkey.inventoryItemStatus(),
                turkey.catchWeightFlag(), turkey.primaryUom(), turkey.shelfLifeDays(), turkey.caseToPiece(),
                turkey.casePerPallet(), turkey.boxTare(), turkey.target()));
        assertFalse(get("/products").body().contains("E2E EDITED TURKEY"));
        station.sync.syncNow();
        assertTrue(get("/products").body().contains("E2E EDITED TURKEY"));
        assertEquals("v4", live());
    }

    private static void deliver(String version) {
        catalog.publish(version);
        station.sync.syncNow();
        station.updater.tick();
    }

    private static void passProbation() {
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        station.updater.tick();
        assertFalse(station.updater.probationRunning());
    }

    private static String live() throws Exception {
        return new ObjectMapper().readTree(get("/kernel/version").body()).path("module").asText(null);
    }

    private static void assertPrinted(boolean expected) throws Exception {
        String body = print();
        String message = expected ? "Printed box" : "go through, press Print again";
        assertTrue(body.contains(message), body);
    }

    private static String print() throws Exception {
        HttpResponse<String> r = postPrint();
        assertEquals(200, r.statusCode(), r.body());
        return r.body();
    }

    private static HttpResponse<String> postPrint() throws Exception {
        String csrf = new ObjectMapper().readTree(get("/kernel/version").body()).path("csrf").asText();
        String form = PRINT_FORM.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return http.send(HttpRequest.newBuilder(uri("/print"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-CSRF-Token", csrf)
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static URI uri(String path) {
        return URI.create("http://127.0.0.1:" + station.server.port() + path);
    }

    private static boolean tableExists(String name) throws Exception {
        return count("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = '" + name + "'") == 1;
    }

    private static long count(String sql) {
        return station.db.read(c -> {
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
                return rs.getLong(1);
            }
        });
    }

    private static final class StepClock extends Clock {
        private volatile Instant now;

        StepClock(Instant start) {
            now = start;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final class FakeHardware implements Hardware {
        final List<String> printed = new CopyOnWriteArrayList<>();

        public ScaleReading scale() {
            return new ScaleReading("12.34", "lb", true, "ok", Instant.now());
        }

        public PrinterState printer() {
            return new PrinterState("ready", "");
        }

        public void print(String zpl) {
            printed.add(zpl);
        }
    }
}
