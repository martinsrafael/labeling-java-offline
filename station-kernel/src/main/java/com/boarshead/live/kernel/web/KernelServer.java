package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class KernelServer implements AutoCloseable {

    public static final int PORT = 4002;
    private static final int MAX_BODY = 1 << 20;

    private final HttpServer server;
    private final ExecutorService executor;
    private final Router router;
    private final RequestGuard guard;

    private KernelServer(HttpServer server, ExecutorService executor, Router router, RequestGuard guard) {
        this.server = server;
        this.executor = executor;
        this.router = router;
        this.guard = guard;
    }

    public static KernelServer start(Router router, int port) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            ExecutorService executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("kernel-http-", 0).factory());
            server.setExecutor(executor);
            KernelServer kernel = new KernelServer(server, executor, router, new RequestGuard(server.getAddress().getPort()));
            server.createContext("/", kernel::handle);
            server.start();
            return kernel;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot bind 127.0.0.1:" + port, e);
        }
    }

    public int port() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            Response response;
            try {
                response = dispatch(ex);
            } catch (IllegalArgumentException e) {
                response = Response.status(400, "Bad request");
            } catch (Exception | LinkageError | StackOverflowError e) {
                System.err.println("500 on " + ex.getRequestMethod() + " " + ex.getRequestURI() + ": " + e);
                e.printStackTrace();
                response = Response.status(500, "Internal error");
            }
            write(ex, response);
        }
    }

    private Response dispatch(HttpExchange ex) throws Exception {
        var h = ex.getRequestHeaders();
        String method = ex.getRequestMethod();
        if (!guard.allows(method, h.getFirst("Host"), h.getFirst("Origin"), h.getFirst("Content-Type"),
                h.getFirst("Content-Length"), h.getFirst("Transfer-Encoding"))) {
            return Response.status(403, "Forbidden");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        h.forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v.getFirst()));
        Map<String, String> form = new LinkedHashMap<>();
        if (!method.equals("GET") && !method.equals("HEAD")) {
            byte[] body = ex.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) {
                return Response.status(413, "Too large");
            }
            String text = new String(body, StandardCharsets.UTF_8);
            String type = headers.getOrDefault("content-type", "");
            if (type.toLowerCase(Locale.ROOT).startsWith("application/json")) {
                form.put("_body", text);
            } else {
                form.putAll(FormDecoding.parse(text));
            }
        }
        String rawQuery = ex.getRequestURI().getRawQuery();
        Map<String, String> query = FormDecoding.parse(rawQuery);
        return router.route(new Request(method, ex.getRequestURI().getPath(), query, form, headers));
    }

    private static void write(HttpExchange ex, Response r) throws IOException {
        ex.getResponseHeaders().set("Content-Type", r.contentType());
        r.headers().forEach((k, v) -> ex.getResponseHeaders().set(k, v));
        boolean empty = r.body().length == 0 || ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(r.status(), empty ? -1 : r.body().length);
        if (!empty) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(r.body());
            }
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
