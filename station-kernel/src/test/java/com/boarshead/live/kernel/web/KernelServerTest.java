package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KernelServerTest {

    @TempDir
    Path dir;

    @Test
    void servesSupportAndRejectsPostWithoutToken() throws Exception {
        Fixture f = new Fixture(dir);
        try (KernelServer server = KernelServer.start(f.router, 0)) {
            HttpClient client = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + server.port();
            assertEquals(200, client.send(HttpRequest.newBuilder(URI.create(base + "/support")).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
            HttpRequest post = HttpRequest.newBuilder(URI.create(base + "/setup"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("serverUrl=http%3A%2F%2Fx")).build();
            assertEquals(403, client.send(post, HttpResponse.BodyHandlers.discarding()).statusCode());
        }
    }

    @Test
    void internalErrorIsLoggedWithStackTrace() throws Exception {
        Fixture f = new Fixture(dir);
        f.state.setServerUrl("http://srv:4000");
        f.router.setGeneration(new ModuleGeneration() {
            public Response handle(Request req) {
                throw new IllegalStateException("boom from module");
            }

            public String version() {
                return "v1";
            }

            public String uiHash() {
                return "";
            }
        });
        PrintStream before = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        try (KernelServer server = KernelServer.start(f.router, 0)) {
            HttpResponse<Void> r = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/history")).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertEquals(500, r.statusCode());
        } finally {
            System.setErr(before);
        }
        String log = err.toString(StandardCharsets.UTF_8);
        assertTrue(log.contains("500 on GET /history") && log.contains("boom from module"), log);
        assertTrue(log.contains("\tat "), "stack trace is printed: " + log);
    }
}
