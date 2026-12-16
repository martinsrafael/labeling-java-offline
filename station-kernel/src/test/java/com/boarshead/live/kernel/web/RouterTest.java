package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterTest {

    @TempDir
    Path dir;

    private static String text(Response r) {
        return new String(r.body(), StandardCharsets.UTF_8);
    }

    @Test
    void rootRedirectsToSetupWithoutServerUrl() throws Exception {
        Fixture f = new Fixture(dir);
        Response r = f.router.route(Fixture.get("/"));
        assertEquals(303, r.status());
        assertEquals("/setup", r.headers().get("Location"));
    }

    @Test
    void rootShowsWaitingPageWithoutModule() throws Exception {
        Fixture f = new Fixture(dir);
        f.state.setServerUrl("http://localhost:4000");
        Response r = f.router.route(Fixture.get("/"));
        assertEquals(200, r.status());
        assertTrue(text(r).contains("Waiting for first sync"));
    }

    @Test
    void supportAlwaysWorks() throws Exception {
        Fixture f = new Fixture(dir);
        assertEquals(200, f.router.route(Fixture.get("/support")).status());
        assertEquals(200, f.router.route(Fixture.get("/support/status.json")).status());
    }

    @Test
    void versionReportsNullModuleThenLoadedModule() throws Exception {
        Fixture f = new Fixture(dir);
        assertEquals("{\"module\":null,\"csrf\":\"" + f.csrf.value() + "\"}", text(f.router.route(Fixture.get("/kernel/version"))));
        f.router.setGeneration(new ModuleGeneration() {
            public Response handle(com.boarshead.live.api.Request req) {
                return Response.html("module page " + req.path());
            }

            public String version() {
                return "v1";
            }

            public String uiHash() {
                return "abc";
            }
        });
        f.state.setServerUrl("http://localhost:4000");
        assertEquals("{\"module\":\"v1\",\"csrf\":\"" + f.csrf.value() + "\"}", text(f.router.route(Fixture.get("/kernel/version"))));
        assertEquals("module page /print", text(f.router.route(Fixture.get("/print"))));
    }

    @Test
    void activityRecordsLastInput() throws Exception {
        Fixture f = new Fixture(dir);
        long before = System.currentTimeMillis();
        Response r = f.router.route(new com.boarshead.live.api.Request("POST", "/kernel/activity",
                java.util.Map.of(), java.util.Map.of("_body", "{\"at\":1234}"), java.util.Map.of()));
        assertEquals(204, r.status());
        long at = f.router.lastActivityMs();
        org.junit.jupiter.api.Assertions.assertTrue(at >= before && at <= System.currentTimeMillis(), "recorded " + at);
    }

    @Test
    void liveUpdateScriptIsServed() throws Exception {
        Fixture f = new Fixture(dir);
        Response r = f.router.route(Fixture.get("/static/kernel/live-update.js"));
        assertEquals(200, r.status());
        org.junit.jupiter.api.Assertions.assertTrue(r.contentType().startsWith("text/javascript"));
        org.junit.jupiter.api.Assertions.assertTrue(new String(r.body(), java.nio.charset.StandardCharsets.UTF_8)
                .contains("X-CSRF-Token"));
    }

    @Test
    void staticKernelCssIsServed() throws Exception {
        Fixture f = new Fixture(dir);
        assertEquals(200, f.router.route(Fixture.get("/static/kernel/kernel.css")).status());
        assertEquals(200, f.router.route(Fixture.get("/static/kernel/htmx.min.js")).status());
        assertEquals(404, f.router.route(Fixture.get("/static/kernel/../x")).status());
    }

    @Test
    void blankServerUrlRedirectsToSetup() throws Exception {
        Fixture f = new Fixture(dir);
        f.state.put("serverUrl", "  ");
        assertEquals(303, f.router.route(Fixture.get("/")).status());
    }

    @Test
    void modulePostNeedsCsrfHeader() throws Exception {
        Fixture f = new Fixture(dir);
        f.state.setServerUrl("http://localhost:4000");
        f.router.setGeneration(new ModuleGeneration() {
            public Response handle(com.boarshead.live.api.Request req) {
                return Response.html("ok");
            }

            public String version() {
                return "v1";
            }

            public String uiHash() {
                return "h";
            }
        });
        var withHeader = new com.boarshead.live.api.Request("POST", "/print", java.util.Map.of(), java.util.Map.of(),
                java.util.Map.of("x-csrf-token", f.csrf.value()));
        assertEquals(200, f.router.route(withHeader).status());
        assertEquals(403, f.router.route(Fixture.post("/print", java.util.Map.of())).status());
    }
}
