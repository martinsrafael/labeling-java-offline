package com.boarshead.live.server.releases;

import com.boarshead.live.server.data.Db;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

@Component
public class ReleaseCatalog {

    private static final Logger log = LoggerFactory.getLogger(ReleaseCatalog.class);
    private static final String KEY = "published_release";
    private static final String PUBLISHED_ONCE = "published_once:";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9.-]{0,63}");

    public record Skipped(String file, String reason) {
    }

    private record Scan(List<ReleaseInfo> releases, List<Skipped> skipped) {
    }

    private final Path dir;
    private final Db db;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Set<String> logged = new HashSet<>();

    @Autowired
    public ReleaseCatalog(@Value("${app.releases}") String dir, Db db) {
        this(Path.of(dir), db);
    }

    public ReleaseCatalog(Path dir, Db db) {
        this.dir = dir;
        this.db = db;
    }

    @PostConstruct
    void logStartup() {
        log.info("Releases folder {} holds {} release(s)", dir.toAbsolutePath().normalize(), available().size());
    }

    public Path dir() {
        return dir.toAbsolutePath().normalize();
    }

    public List<ReleaseInfo> available() {
        return scan().releases();
    }

    public List<Skipped> skipped() {
        return scan().skipped();
    }

    private Scan scan() {
        List<ReleaseInfo> found = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return new Scan(found, skipped);
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(f -> f.getFileName().toString().endsWith(".zip")).sorted().toList()) {
                try {
                    found.add(read(f));
                } catch (IOException | RuntimeException e) {
                    String reason = e.getMessage() == null ? e.toString() : e.getMessage();
                    skipped.add(new Skipped(f.getFileName().toString(), reason));
                    logSkipped(f, reason);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        found.sort(Comparator.comparingInt(ReleaseInfo::releaseSeq));
        return new Scan(found, skipped);
    }

    private synchronized void logSkipped(Path f, String reason) {
        String key = f + "|" + f.toFile().lastModified() + "|" + reason;
        if (logged.add(key)) {
            log.warn("Skipped release zip {}: {}", f.getFileName(), reason);
        }
    }

    public Optional<ReleaseInfo> find(String version) {
        return available().stream().filter(r -> r.version().equals(version)).findFirst();
    }

    public synchronized void publish(String version) {
        ReleaseInfo release = find(version).orElseThrow(() -> new NoSuchElementException(version));
        Optional<ReleaseInfo> current = published();
        // stations only take a higher sequence, so publishing an older release would change nothing on them
        if (current.isPresent() && release.releaseSeq() <= current.get().releaseSeq()
                && !release.version().equals(current.get().version())) {
            throw new IllegalStateException("Release " + version + " is older than the published "
                    + current.get().version() + ". Use Roll back to instead.");
        }
        db.write(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "MERGE INTO meta(key, value) KEY(key) VALUES(?, ?)")) {
                s.setString(1, KEY);
                s.setString(2, release.version());
                s.executeUpdate();
                s.setString(1, PUBLISHED_ONCE + release.version());
                s.setString(2, "1");
                s.executeUpdate();
            }
            return null;
        });
    }

    private boolean everPublished(String version) {
        return db.read(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM meta WHERE key=?")) {
                s.setString(1, PUBLISHED_ONCE + version);
                try (ResultSet rs = s.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    public Optional<ReleaseInfo> published() {
        String version = db.read(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT value FROM meta WHERE key=?")) {
                s.setString(1, KEY);
                try (ResultSet rs = s.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
        return version == null ? Optional.empty() : find(version);
    }

    public synchronized void rollBackTo(String version) {
        ReleaseInfo source = find(version).orElseThrow(() -> new NoSuchElementException(version));
        int seq = available().stream().mapToInt(ReleaseInfo::releaseSeq).max().orElse(0) + 1;
        String newVersion = version.replaceFirst("-r\\d+$", "") + "-r" + seq;
        if (!NAME.matcher(newVersion).matches() || newVersion.contains("..")) {
            throw new IllegalArgumentException("Release name " + newVersion + " is too long or not allowed; upload it under a shorter name.");
        }
        Path target = dir.resolve(newVersion + ".zip");
        try (ZipFile in = new ZipFile(source.file().toFile())) {
            writeWithModuleJson(in, target, newVersion, seq);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        publish(newVersion);
    }

    public synchronized ReleaseInfo upload(String name, byte[] body, boolean replace, boolean publish) {
        if (name == null || !NAME.matcher(name).matches() || name.contains("..")) {
            throw new IllegalArgumentException(
                    "Release name must be 1-64 letters, digits, dots or dashes and start with a letter or digit.");
        }
        Path target = dir.resolve(name + ".zip");
        if (everPublished(name)) {
            throw new IllegalStateException("Release " + name + " was published before, and stations never take the same name twice."
                    + " Upload it under a new name.");
        }
        if (Files.exists(target) && !replace) {
            throw new IllegalStateException("Release " + name + " already exists. Send replace=true to overwrite it.");
        }
        Path temp = null;
        Path stamped = null;
        try {
            Files.createDirectories(dir);
            temp = Files.createTempFile(dir, ".upload-", ".tmp");
            Files.write(temp, body);
            try {
                read(temp);
            } catch (IOException | RuntimeException e) {
                throw new IllegalArgumentException("The body is not a readable release zip: " + e.getMessage());
            }
            int seq = available().stream().mapToInt(ReleaseInfo::releaseSeq).max().orElse(0) + 1;
            stamped = Files.createTempFile(dir, ".upload-", ".tmp");
            try (ZipFile in = new ZipFile(temp.toFile())) {
                writeWithModuleJson(in, stamped, name, seq);
            }
            Files.move(stamped, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            ReleaseInfo info = find(name).orElseThrow();
            log.info("Uploaded release {} with sequence {}", name, seq);
            if (publish) {
                publish(name);
            }
            return info;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            try {
                if (temp != null) {
                    Files.deleteIfExists(temp);
                }
                if (stamped != null) {
                    Files.deleteIfExists(stamped);
                }
            } catch (IOException ignored) {
            }
        }
    }

    private void writeWithModuleJson(ZipFile in, Path target, String version, int seq) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            var entries = in.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                out.putNextEntry(new ZipEntry(entry.getName()));
                if (entry.getName().equals("module.json")) {
                    ObjectNode node = (ObjectNode) mapper.readTree(in.getInputStream(entry));
                    node.put("version", version).put("releaseSeq", seq);
                    out.write(mapper.writeValueAsBytes(node));
                } else {
                    in.getInputStream(entry).transferTo(out);
                }
                out.closeEntry();
            }
        }
    }

    private ReleaseInfo read(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry entry = zip.getEntry("module.json");
            if (entry == null) {
                throw new IOException("no module.json in the zip");
            }
            ObjectNode node = (ObjectNode) mapper.readTree(zip.getInputStream(entry));
            if (!node.hasNonNull("version") || !node.hasNonNull("releaseSeq")) {
                throw new IOException("module.json has no version or releaseSeq");
            }
            Map<String, Object> features = mapper.convertValue(node.path("features"), new TypeReference<>() { });
            return new ReleaseInfo(node.get("version").asText(), node.get("releaseSeq").asInt(),
                    node.path("mainClass").asText(), node.path("apiVersion").asInt(), features, file);
        } catch (ClassCastException e) {
            throw new IOException("module.json is not a JSON object");
        }
    }
}
