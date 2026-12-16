package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SetupPageTest {

    @TempDir
    Path dir;

    private Map<String, String> form(Fixture f, boolean withToken) {
        Map<String, String> m = new HashMap<>();
        if (withToken) {
            m.put("_csrf", f.csrf.value());
        }
        m.put("serverUrl", "http://srv:4000");
        m.put("stationId", "9");
        m.put("scalePort", "COM3");
        m.put("scaleBaud", "9600");
        m.put("scaleFraming", "8N1");
        m.put("scaleDelimiter", "CRLF");
        m.put("printerPort", "COM4");
        m.put("printerBaud", "19200");
        m.put("printerFraming", "8N1");
        m.put("printerFlow", "none");
        return m;
    }

    @Test
    void validPostStoresValuesAndRedirects() throws Exception {
        Fixture f = new Fixture(dir);
        Response r = f.router.route(Fixture.post("/setup", form(f, true)));
        assertEquals(303, r.status());
        assertEquals("/setup?saved=1", r.headers().get("Location"));
        assertEquals("http://srv:4000", f.state.serverUrl());
        assertEquals("9", f.state.stationId());
        assertEquals(19200, f.state.printerSettings().baud());
        assertEquals(2, f.applied.size());
        assertEquals("COM3", f.applied.get(0).port());
    }

    @Test
    void stationIdThatIsNotANumberFrom1To999IsRefused() throws Exception {
        for (String bad : new String[] {"st-9", "0", "1000", "012"}) {
            Fixture f = new Fixture(dir);
            Map<String, String> m = form(f, true);
            m.put("stationId", bad);
            Response r = f.router.route(Fixture.post("/setup", m));
            assertEquals(200, r.status(), bad);
            assertTrue(new String(r.body(), java.nio.charset.StandardCharsets.UTF_8).contains("number from 1 to 999"), bad);
        }
    }

    @Test
    void printerShiftIsStored() throws Exception {
        Fixture f = new Fixture(dir);
        Map<String, String> m = form(f, true);
        m.put("printerShiftRight", "60");
        m.put("printerShiftDown", "-8");
        assertEquals(303, f.router.route(Fixture.post("/setup", m)).status());
        assertEquals(60, f.state.printerSettings().shiftRightDots());
        assertEquals(-8, f.state.printerSettings().shiftDownDots());
        assertEquals(60, f.applied.get(1).shiftRightDots());
    }

    @Test
    void printerShiftOutOfRangeIsRefused() throws Exception {
        Fixture f = new Fixture(dir);
        Map<String, String> m = form(f, true);
        m.put("printerShiftDown", "121");
        Response r = f.router.route(Fixture.post("/setup", m));
        assertEquals(200, r.status());
        assertEquals(0, f.state.printerSettings().shiftDownDots());
        assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("move down -120 to 120 dots"));
    }

    @Test
    void syncSettingsAreStored() throws Exception {
        Fixture f = new Fixture(dir);
        assertTrue(f.state.autoSync());
        assertEquals(10, f.state.syncEverySeconds());
        Map<String, String> m = form(f, true);
        m.put("syncShown", "1");
        m.put("syncEvery", "5");
        m.put("syncUnit", "hours");
        assertEquals(303, f.router.route(Fixture.post("/setup", m)).status());
        assertEquals(false, f.state.autoSync());
        assertEquals(5 * 3600, f.state.syncEverySeconds());
        String page = new String(f.router.route(Fixture.get("/setup")).body(), StandardCharsets.UTF_8);
        assertTrue(page.contains("name=\"syncEvery\" value=\"5\""));
    }

    @Test
    void scaleReadTimeoutIsStored() throws Exception {
        Fixture f = new Fixture(dir);
        assertEquals(1000, f.state.scaleSettings().readTimeoutMs());
        Map<String, String> m = form(f, true);
        m.put("scaleReadTimeout", "250");
        assertEquals(303, f.router.route(Fixture.post("/setup", m)).status());
        assertEquals(250, f.state.scaleSettings().readTimeoutMs());
        String page = new String(f.router.route(Fixture.get("/setup")).body(), StandardCharsets.UTF_8);
        assertTrue(page.contains("name=\"scaleReadTimeout\" type=\"number\" min=\"50\" max=\"10000\" value=\"250\""));
    }

    @Test
    void scaleReadTimeoutOutOfRangeIsRefused() throws Exception {
        Fixture f = new Fixture(dir);
        Map<String, String> m = form(f, true);
        m.put("scaleReadTimeout", "5");
        Response r = f.router.route(Fixture.post("/setup", m));
        assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("Read timeout must be 50 to 10000 ms"));
        assertEquals(1000, f.state.scaleSettings().readTimeoutMs());
    }

    @Test
    void settingsSavedWithoutAReadTimeoutUseTheDefault() throws Exception {
        String saved = "{\"port\":\"COM4\",\"baud\":9600,\"framing\":\"8N1\",\"delimiter\":\"CRLF\",\"flowControl\":\"none\"}";
        assertEquals(1000, new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(saved, com.boarshead.live.kernel.state.SerialSettings.class).readTimeoutMs());
    }

    @Test
    void tooShortSyncIntervalIsRefused() throws Exception {
        Fixture f = new Fixture(dir);
        Map<String, String> m = form(f, true);
        m.put("syncEvery", "2");
        m.put("syncUnit", "seconds");
        Response r = f.router.route(Fixture.post("/setup", m));
        assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("at least 5 seconds"));
        assertEquals(10, f.state.syncEverySeconds());
    }

    @Test
    void syncNowRunsASyncAndShowsTheResult() throws Exception {
        Fixture f = new Fixture(dir);
        java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
        com.boarshead.live.kernel.sync.SyncStatus sync = new com.boarshead.live.kernel.sync.SyncStatus() {
            public com.boarshead.live.kernel.sync.SyncInfo info() {
                return new com.boarshead.live.kernel.sync.SyncInfo("4-VILLARICA", java.time.Instant.now(), true, null);
            }

            public com.boarshead.live.kernel.sync.SyncInfo syncNow() {
                runs.incrementAndGet();
                return info();
            }
        };
        Router router = new Router(f.state, f.db, f.csrf, com.boarshead.live.kernel.hardware.HardwareControl.NONE,
                sync, (url, id) -> null);
        Response unsaved = router.route(Fixture.post("/setup/sync", form(f, true)));
        assertTrue(new String(unsaved.body(), StandardCharsets.UTF_8).contains("Save the server URL"));
        assertEquals(0, runs.get());
        f.state.setServerUrl("http://srv:4000");
        f.state.setStationId("st-9");
        Response r = router.route(Fixture.post("/setup/sync", form(f, true)));
        assertEquals(1, runs.get());
        assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("Synced. Data version 4-VILLARICA"));
    }

    @Test
    void postWithoutTokenIsForbidden() throws Exception {
        Fixture f = new Fixture(dir);
        assertEquals(403, f.router.route(Fixture.post("/setup", form(f, false))).status());
        assertEquals(null, f.state.serverUrl());
    }

    @Test
    void pageListsPortChoices() throws Exception {
        Fixture f = new Fixture(dir);
        String html = new String(f.router.route(Fixture.get("/setup")).body(), StandardCharsets.UTF_8);
        assertTrue(html.contains("COM4"));
        assertTrue(html.contains(f.csrf.value()));
    }

    @Test
    void applyFailureIsShownAndSettingsStay() throws Exception {
        Fixture f = new Fixture(dir);
        Router failing = new Router(f.state, f.db, f.csrf, new com.boarshead.live.kernel.hardware.HardwareControl() {
            public java.util.List<com.boarshead.live.kernel.hardware.PortChoice> ports() {
                return java.util.List.of();
            }

            public void apply(com.boarshead.live.kernel.state.SerialSettings s, com.boarshead.live.kernel.state.SerialSettings p) {
                throw new IllegalStateException("Access is denied (COM3)");
            }
        }, com.boarshead.live.kernel.sync.SyncStatus.NONE, (url, id) -> null);
        Response r = failing.route(Fixture.post("/setup", form(f, true)));
        assertEquals(200, r.status());
        assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("Access is denied (COM3)"));
        assertEquals("COM3", f.state.scaleSettings().port());
    }

    @Test
    void testConnectionShowsResult() throws Exception {
        Fixture f = new Fixture(dir);
        Router bad = new Router(f.state, f.db, f.csrf, com.boarshead.live.kernel.hardware.HardwareControl.NONE,
                com.boarshead.live.kernel.sync.SyncStatus.NONE, (url, id) -> "Connection refused");
        Response r = bad.route(Fixture.post("/setup/test", form(f, true)));
        assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("Connection refused"));
        Response ok = f.router.route(Fixture.post("/setup/test", form(f, true)));
        assertTrue(new String(ok.body(), StandardCharsets.UTF_8).contains("Connection OK"));
    }

    @Test
    void testConnectionNeedsStationId() throws Exception {
        Fixture f = new Fixture(dir);
        java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();
        Router router = new Router(f.state, f.db, f.csrf, com.boarshead.live.kernel.hardware.HardwareControl.NONE,
                com.boarshead.live.kernel.sync.SyncStatus.NONE, (url, id) -> {
                    probes.incrementAndGet();
                    return null;
                });
        Map<String, String> m = form(f, true);
        m.put("stationId", "  ");

        String html = new String(router.route(Fixture.post("/setup/test", m)).body(), StandardCharsets.UTF_8);

        assertTrue(html.contains("Enter the station id first"), html);
        assertEquals(0, probes.get());
    }

    @Test
    void blankServerUrlIsStoredAsUnset() throws Exception {
        Fixture f = new Fixture(dir);
        f.state.setServerUrl("http://old");
        Map<String, String> m = form(f, true);
        m.put("serverUrl", "  ");
        f.router.route(Fixture.post("/setup", m));
        assertEquals(null, f.state.serverUrl());
        String html = new String(f.router.route(Fixture.post("/setup/test", m)).body(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Enter the server URL first"));
    }
}
