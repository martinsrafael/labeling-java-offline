package com.boarshead.live.kernel.web;

import com.boarshead.live.kernel.sync.SyncClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManifestProbeTest {

    private HttpServer server;
    private String url;
    private volatile String seenId;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sync/ups", exchange -> {
            seenId = exchange.getRequestHeaders().getFirst("X-Client-Id");
            String secret = exchange.getRequestHeaders().getFirst("X-Client-Secret");
            boolean ok = seenId != null && !seenId.isBlank() && SyncClient.CLIENT_SECRET.equals(secret);
            byte[] body = ok ? "{}".getBytes() : new byte[0];
            exchange.sendResponseHeaders(ok ? 200 : 401, ok ? body.length : -1);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sendsStationIdAndSecret() {
        assertNull(ManifestProbe.http().check(url, "st-9"));
        assertEquals("st-9", seenId);
    }

    @Test
    void refusedCredentialsAreNotReportedAsNetworkFailure() {
        String result = ManifestProbe.http().check(url, " ");
        assertTrue(result.contains("refused the station credentials"), result);
    }
}
