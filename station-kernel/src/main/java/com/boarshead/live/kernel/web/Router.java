package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.hardware.HardwareControl;
import com.boarshead.live.kernel.module.ActivityTracker;
import com.boarshead.live.kernel.module.RetiredLoaders;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.SyncStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public final class Router {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STATIC_PREFIX = "/static/kernel/";
    private static final String CLASSPATH_STATIC = "station-kernel/static/";
    private static final String MODULE_STATIC_PREFIX = "/static/module/";
    private static final String HTMX_RESOURCE = "META-INF/resources/webjars/htmx.org/2.0.4/dist/htmx.min.js";

    private final KernelState state;
    private final CsrfToken csrf;
    private final SetupPage setup;
    private final SupportPage support;
    private final WaitingPage waiting;
    private final ActivityTracker activity;
    private final AtomicReference<ModuleGeneration> generation = new AtomicReference<>();
    private volatile String waitingReason;
    private volatile boolean starting;
    private volatile DevHardwarePage dev;

    public Router(KernelState state, KernelDb db, CsrfToken csrf, HardwareControl hardware, SyncStatus sync,
                  ManifestProbe probe) {
        this(state, db, csrf, hardware, sync, probe, new ActivityTracker(Clock.systemUTC()));
    }

    public Router(KernelState state, KernelDb db, CsrfToken csrf, HardwareControl hardware, SyncStatus sync,
                  ManifestProbe probe, ActivityTracker activity) {
        Views views = new Views();
        this.state = state;
        this.csrf = csrf;
        this.activity = activity;
        this.setup = new SetupPage(views, state, csrf, hardware, probe, sync);
        this.support = new SupportPage(views, state, db, sync, generation::get);
        this.waiting = new WaitingPage(views);
    }

    public void devPage(DevHardwarePage page) {
        dev = page;
    }

    public void testPrinter(com.boarshead.live.api.Hardware hardware) {
        support.printer(hardware, csrf);
    }

    public void retiredLoaders(RetiredLoaders loaders) {
        support.retiredLoaders(loaders);
    }

    public void setGeneration(ModuleGeneration next) {
        swap(next);
    }

    public ModuleGeneration swap(ModuleGeneration next) {
        if (next != null) {
            waitingReason = null;
            starting = false;
        }
        return generation.getAndSet(next);
    }

    public ModuleGeneration showWaiting(String reason) {
        waitingReason = reason;
        starting = false;
        return generation.getAndSet(null);
    }

    public void showStarting() {
        starting = true;
    }

    public ModuleGeneration generation() {
        return generation.get();
    }

    public long lastActivityMs() {
        return activity.lastMs();
    }

    public Response route(Request req) throws Exception {
        String path = req.path();
        boolean post = req.method().equals("POST");
        if (post && !path.equals("/kernel/activity") && !csrfOk(req)) {
            return Response.status(403, "Forbidden");
        }
        return switch (path) {
            case "/setup" -> post ? setup.save(req) : setup.show(req);
            case "/setup/test" -> post ? setup.testConnection(req) : Response.status(405, "Method not allowed");
            case "/setup/sync" -> post ? setup.syncNow(req) : Response.status(405, "Method not allowed");
            case "/support" -> support.page();
            case "/support/db" -> support.database(req);
            case "/support/print" -> post ? support.testPrint(req) : Response.status(405, "Method not allowed");
            case "/support/status.json" -> support.json("1".equals(req.query().get("gc")));
            case "/kernel/version" -> version();
            case "/kernel/activity" -> post ? activity(req) : Response.status(405, "Method not allowed");
            case DevHardwarePage.PATH, DevHardwarePage.RELOAD -> dev == null ? Response.status(404, "Not found") : dev.handle(req);
            default -> path.startsWith(STATIC_PREFIX) ? staticFile(path.substring(STATIC_PREFIX.length()))
                    : path.startsWith(MODULE_STATIC_PREFIX) ? moduleStatic(path.substring(MODULE_STATIC_PREFIX.length()))
                    : other(req);
        };
    }

    private Response other(Request req) throws Exception {
        if (req.path().equals("/") && state.serverUrl() == null) {
            return Response.redirect("/setup");
        }
        ModuleGeneration module = generation.get();
        if (module != null) {
            return module.handle(req);
        }
        return starting ? waiting.starting() : waiting.render(waitingReason);
    }

    private Response version() {
        ModuleGeneration module = generation.get();
        String v = module == null ? "null" : "\"" + module.version().replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        return Response.json("{\"module\":" + v + ",\"csrf\":\"" + csrf.value() + "\"}");
    }

    private Response activity(Request req) {
        try {
            JsonNode at = JSON.readTree(req.form().getOrDefault("_body", "")).get("at");
            if (at == null || !at.canConvertToLong()) {
                return Response.status(400, "Expected {\"at\":epochMs}");
            }
            // the kernel's own clock decides idleness, so a skewed or hostile "at" cannot hold off a switch
            activity.touch();
            return new Response(204, "text/plain; charset=utf-8", new byte[0], Map.of());
        } catch (IOException e) {
            return Response.status(400, "Expected {\"at\":epochMs}");
        }
    }

    private boolean csrfOk(Request req) {
        String header = req.headers().get(CsrfToken.HEADER.toLowerCase());
        return csrf.matches(header) || csrf.matches(req.form().get(CsrfToken.FIELD));
    }

    private Response moduleStatic(String name) throws IOException {
        ModuleGeneration module = generation.get();
        if (module == null || name.isEmpty() || name.contains("..") || name.contains("\\")) {
            return Response.status(404, "Not found");
        }
        try (InputStream in = module.resource("module/static/" + name)) {
            if (in == null) {
                return Response.status(404, "Not found");
            }
            return new Response(200, contentType(name), in.readAllBytes(), Map.of("Cache-Control", "no-cache"));
        }
    }

    private static String contentType(String name) {
        String type = java.net.URLConnection.guessContentTypeFromName(name);
        if (name.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (name.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        return type == null ? "application/octet-stream" : type;
    }

    private Response staticFile(String name) throws IOException {
        if (name.isEmpty() || name.contains("..") || name.contains("/") || name.contains("\\")) {
            return Response.status(404, "Not found");
        }
        String resource = name.equals("htmx.min.js") ? HTMX_RESOURCE : CLASSPATH_STATIC + name;
        try (InputStream in = Router.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return Response.status(404, "Not found");
            }
            String type = name.endsWith(".css") ? "text/css; charset=utf-8" : "text/javascript; charset=utf-8";
            return new Response(200, type, in.readAllBytes(), Map.of("Cache-Control", "no-cache"));
        }
    }
}
