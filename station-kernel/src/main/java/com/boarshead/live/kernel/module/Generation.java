package com.boarshead.live.kernel.module;

import com.boarshead.live.api.Handler;
import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.Routes;
import com.boarshead.live.api.SelfCheckResult;
import com.boarshead.live.api.StationModule;
import com.boarshead.live.kernel.web.ModuleGeneration;

import java.beans.Introspector;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

public final class Generation implements ModuleGeneration, AutoCloseable {

    public interface Listener {
        Listener NONE = new Listener() { };

        default void error(String detail) {
        }
    }

    private final String version;
    private final Path dir;
    private final FilteringChildFirstClassLoader loader;
    private final String uiHash;
    private final Map<String, Handler> getRoutes = new ConcurrentHashMap<>();
    private final Map<String, Handler> postRoutes = new ConcurrentHashMap<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final Set<ThreadGroup> platformGroups = ConcurrentHashMap.newKeySet();
    private volatile boolean ranOnVirtual;
    private volatile boolean routesOpen;
    private volatile Listener listener = Listener.NONE;
    private volatile StationModule module;
    private volatile ModuleContext context;
    private boolean closed;

    private Generation(String version, Path dir, FilteringChildFirstClassLoader loader, String uiHash) {
        this.version = version;
        this.dir = dir;
        this.loader = loader;
        this.uiHash = uiHash;
    }

    static Generation open(String version, Path dir, Path resourcesFirst) throws IOException {
        List<Path> jars = jars(dir);
        List<URL> urls = new ArrayList<>();
        if (resourcesFirst != null) {
            urls.add(resourcesFirst.toUri().toURL());
        }
        for (Path jar : jars) {
            try {
                urls.add(jar.toUri().toURL());
            } catch (MalformedURLException e) {
                throw new IOException(e);
            }
        }
        FilteringChildFirstClassLoader loader = new FilteringChildFirstClassLoader(
                version, urls.toArray(URL[]::new), Generation.class.getClassLoader());
        return new Generation(version, dir, loader, hash(jars));
    }

    void start(String mainClass, ModuleContext ctx) throws Exception {
        withTccl(() -> {
            Class<?> type = Class.forName(mainClass, true, loader);
            if (type.getClassLoader() != loader || !StationModule.class.isAssignableFrom(type)) {
                throw new IllegalStateException(mainClass + " is not a StationModule from this release");
            }
            module = (StationModule) type.getDeclaredConstructor().newInstance();
            context = ctx;
            routesOpen = true;
            try {
                module.start(ctx);
            } finally {
                routesOpen = false;
            }
            return null;
        });
    }

    public SelfCheckResult selfCheck() throws Exception {
        StationModule m = module;
        ModuleContext ctx = context;
        if (m == null) {
            throw new IllegalStateException("module " + version + " is not started");
        }
        return withTccl(() -> m.selfCheck(ctx));
    }

    @Override
    public Response handle(Request req) {
        inFlight.incrementAndGet();
        try {
            Response r = call(req);
            if (r == null || r.status() >= 500) {
                recordError(req.method() + " " + req.path() + " returned " + (r == null ? "null" : r.status()));
                return r == null ? Response.status(500, "Something went wrong") : r;
            }
            return r;
        } catch (Exception | LinkageError | StackOverflowError e) {
            recordError(req.method() + " " + req.path() + " threw " + e);
            System.err.println("module " + version + ": 500 on " + req.method() + " " + req.path() + ": " + e);
            e.printStackTrace();
            return Response.status(500, "Something went wrong");
        } finally {
            inFlight.decrementAndGet();
        }
    }

    public int inFlight() {
        return inFlight.get();
    }

    Response call(Request req) throws Exception {
        boolean post = req.method().equals("POST");
        Handler h = (post ? postRoutes : getRoutes).get(req.path());
        if (h == null) {
            return !post && req.path().equals("/") ? Response.status(404, "Not found") : toStart(req);
        }
        return withTccl(() -> h.handle(req));
    }

    // htmx follows a 303 inside its XHR and would swap the start page into the target, so ask it to navigate instead
    private static Response toStart(Request req) {
        if (req.headers().containsKey("hx-request")) {
            return new Response(200, "text/plain; charset=utf-8", new byte[0], Map.of("HX-Redirect", "/"));
        }
        return Response.redirect("/");
    }

    Routes routes() {
        return new Routes() {
            public void get(String path, Handler h) {
                register(getRoutes, path, h);
            }

            public void post(String path, Handler h) {
                register(postRoutes, path, h);
            }
        };
    }

    private void register(Map<String, Handler> table, String path, Handler h) {
        if (!routesOpen) {
            throw new IllegalStateException("routes can only be registered during start()");
        }
        table.put(path, h);
    }

    public List<String> getPaths() {
        return getRoutes.keySet().stream().sorted().toList();
    }

    public List<String> postPaths() {
        return postRoutes.keySet().stream().sorted().toList();
    }

    public void listener(Listener l) {
        listener = l == null ? Listener.NONE : l;
    }

    public void recordError(String detail) {
        listener.error(detail);
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public String uiHash() {
        return uiHash;
    }

    @Override
    public InputStream resource(String name) {
        return loader.getResourceAsStream(name);
    }

    public ClassLoader loader() {
        return loader;
    }

    public StationModule module() {
        return module;
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        StationModule m = module;
        if (m != null) {
            try {
                withTccl(() -> {
                    m.stop();
                    return null;
                });
            } catch (Throwable ignored) {
                // a module that fails to stop is still unloaded
            }
        }
        module = null;
        context = null;
        flushIntrospector();
        try {
            loader.close();
        } catch (IOException ignored) {
            // the folder delete reports a jar that is still locked
        }
    }

    // Windows refuses to delete a jar that any handle still has open, so retry briefly after close().
    public boolean deleteFolder() {
        for (int attempt = 0; attempt < 5; attempt++) {
            if (deleteTree(dir)) {
                return true;
            }
            try {
                Thread.sleep(100L * (attempt + 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    static boolean deleteTree(Path dir) {
        if (!Files.exists(dir)) {
            return true;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // The BeanInfo cache is per ThreadGroup, and every virtual thread shares one group.
    private void flushIntrospector() {
        Introspector.flushCaches();
        ThreadGroup here = Thread.currentThread().getThreadGroup();
        for (ThreadGroup group : platformGroups) {
            if (group != here) {
                join(new Thread(group, Introspector::flushCaches, "introspector-flush"));
            }
        }
        if (ranOnVirtual && !Thread.currentThread().isVirtual()) {
            join(Thread.ofVirtual().unstarted(Introspector::flushCaches));
        }
    }

    private static void join(Thread t) {
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private <T> T withTccl(Callable<T> body) throws Exception {
        Thread t = Thread.currentThread();
        if (t.isVirtual()) {
            ranOnVirtual = true;
        } else {
            platformGroups.add(t.getThreadGroup());
        }
        ClassLoader before = t.getContextClassLoader();
        t.setContextClassLoader(loader);
        try {
            return body.call();
        } finally {
            t.setContextClassLoader(before);
        }
    }

    private static List<Path> jars(Path dir) throws IOException {
        Path lib = dir.resolve("lib");
        if (!Files.isDirectory(lib)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(lib)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".jar")).sorted().toList();
        }
    }

    private static String hash(List<Path> jars) throws IOException {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Path jar : jars) {
                if (jar.getFileName().toString().startsWith("module-")) {
                    try (InputStream in = new DigestInputStream(Files.newInputStream(jar), sha)) {
                        in.transferTo(OutputStream.nullOutputStream());
                    }
                }
            }
            return HexFormat.of().formatHex(sha.digest()).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
