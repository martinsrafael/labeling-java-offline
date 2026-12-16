package com.boarshead.live.kernel.module;

import com.boarshead.live.api.StationModule;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class TestModules {

    private TestModules() {
    }

    static Path jar(Path work, Path jar, Map<String, String> sources) throws IOException {
        Path classes = Files.createTempDirectory(work, "classes");
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        List<JavaFileObject> units = new ArrayList<>();
        sources.forEach((name, code) -> units.add(new Source(name, code)));
        StringWriter errors = new StringWriter();
        try (StandardJavaFileManager files = javac.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            List<String> options = List.of("-classpath", apiClasspath(), "-d", classes.toString(), "--release", "25");
            if (!javac.getTask(errors, files, null, options, null, units).call()) {
                throw new IllegalStateException("compile failed: " + errors);
            }
        }
        Files.createDirectories(jar.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar));
             Stream<Path> walk = Files.walk(classes)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry(classes.relativize(p).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(p));
                out.closeEntry();
            }
        }
        return jar;
    }

    static Path zip(Path work, String version, String mainClass, Map<String, String> sources,
                    Map<String, String> migrations) throws IOException {
        return zip(work, version, 1, mainClass, sources, migrations);
    }

    static Path zip(Path work, String version, long releaseSeq, String mainClass, Map<String, String> sources,
                    Map<String, String> migrations) throws IOException {
        Path jar = jar(work, work.resolve("build-" + version).resolve("module-" + version + ".jar"), sources);
        Path zip = work.resolve(version + ".zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            put(out, "module.json", ("{\"version\":\"" + version + "\",\"releaseSeq\":" + releaseSeq + ",\"mainClass\":\"" + mainClass
                    + "\",\"apiVersion\":\"1\",\"features\":{}}").getBytes(StandardCharsets.UTF_8));
            put(out, "lib/module-" + version + ".jar", Files.readAllBytes(jar));
            for (Map.Entry<String, String> m : migrations.entrySet()) {
                put(out, "migrations/" + m.getKey(), m.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return zip;
    }

    static String module(String className, String startBody, String selfCheck) {
        return """
                package t;
                import com.boarshead.live.api.*;
                public class %s implements StationModule {
                    public void start(ModuleContext ctx) throws Exception { %s }
                    public SelfCheckResult selfCheck(ModuleContext ctx) { return %s; }
                    public void stop() { }
                }
                """.formatted(className, startBody, selfCheck);
    }

    private static void put(ZipOutputStream out, String name, byte[] bytes) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(bytes);
        out.closeEntry();
    }

    private static String apiClasspath() {
        try {
            return Path.of(StationModule.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Source extends SimpleJavaFileObject {
        private final String code;

        Source(String className, String code) {
            super(URI.create("string:///" + className.replace('.', '/') + Kind.SOURCE.extension), Kind.SOURCE);
            this.code = code;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return code;
        }

        @Override
        public OutputStream openOutputStream() {
            throw new UnsupportedOperationException();
        }
    }
}
