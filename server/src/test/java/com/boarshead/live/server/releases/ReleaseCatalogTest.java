package com.boarshead.live.server.releases;

import com.boarshead.live.server.data.Db;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ReleaseCatalogTest {

    @TempDir
    Path dir;

    Path db;
    ReleaseCatalog catalog;

    @BeforeEach
    void setUp() throws IOException {
        Path releases = Files.createDirectory(dir.resolve("releases"));
        zip(releases.resolve("v1.zip"), "v1", 1);
        zip(releases.resolve("v2.zip"), "v2", 4);
        db = dir.resolve("t.db");
        catalog = new ReleaseCatalog(releases, new Db(db));
    }

    @Test
    void available_listsBothReleases() {
        assertEquals(2, catalog.available().size());
        assertTrue(catalog.published().isEmpty());
    }

    @Test
    void publish_setsManifest() {
        catalog.publish("v2");
        assertEquals("v2", catalog.published().orElseThrow().version());
        assertEquals(4, catalog.published().orElseThrow().releaseSeq());
    }

    @Test
    void publish_survivesRestart() {
        catalog.publish("v1");
        ReleaseCatalog again = new ReleaseCatalog(dir.resolve("releases"), new Db(db));
        assertEquals("v1", again.published().orElseThrow().version());
    }

    @Test
    void rollBackTo_createsHigherSeqCopy() throws IOException {
        catalog.publish("v2");
        catalog.rollBackTo("v1");
        ReleaseInfo p = catalog.published().orElseThrow();
        assertEquals(5, p.releaseSeq());
        assertEquals("v1-r5", p.version());
        try (ZipFile z = new ZipFile(p.file().toFile())) {
            String json = new String(z.getInputStream(z.getEntry("module.json")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(json.contains("\"v1-r5\""));
            assertTrue(z.getEntry("app.txt") != null);
        }
        assertEquals(3, catalog.available().size());
    }

    public static void zip(Path file, String version, int seq) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("module.json"));
            z.write(("{\"version\":\"" + version + "\",\"releaseSeq\":" + seq
                    + ",\"mainClass\":\"x.Main\",\"apiVersion\":1,\"features\":{}}").getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("app.txt"));
            z.write(version.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
    }

    @Test
    void publishingAnOlderReleaseIsRefused() {
        catalog.publish("v2");
        IllegalStateException e = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> catalog.publish("v1"));
        assertTrue(e.getMessage().contains("Roll back to"), e.getMessage());
        assertEquals("v2", catalog.published().orElseThrow().version());
    }

    @Test
    void aPublishedNameCannotBeUploadedAgain() throws IOException {
        catalog.publish("v2");
        Path other = dir.resolve("other.zip");
        zip(other, "x", 1);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> catalog.upload("v2", Files.readAllBytes(other), true, true));
    }

    @Test
    void rollingBackARollbackDoesNotStackSuffixes() {
        catalog.publish("v2");
        catalog.rollBackTo("v1");
        catalog.publish(uploadNewer());
        catalog.rollBackTo("v1-r5");
        assertEquals("v1-r7", catalog.published().orElseThrow().version());
    }

    private String uploadNewer() {
        try {
            Path z = dir.resolve("v3src.zip");
            zip(z, "x", 1);
            return catalog.upload("v3", Files.readAllBytes(z), false, false).version();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
