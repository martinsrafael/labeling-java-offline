package com.boarshead.live.server.sync;

import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.labels.Product;
import com.boarshead.live.server.releases.ReleaseCatalog;
import com.boarshead.live.server.releases.ReleaseCatalogTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncControllerTest {

    static final Path ROOT;

    static {
        try {
            ROOT = Files.createTempDirectory("sync-test");
            Files.createDirectory(ROOT.resolve("releases"));
            ReleaseCatalogTest.zip(ROOT.resolve("releases/v1.zip"), "v1", 1);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("app.db", () -> ROOT.resolve("test.db").toString());
        registry.add("app.releases", () -> ROOT.resolve("releases").toString());
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    CatalogRepository repo;
    @Autowired
    ReleaseCatalog catalog;

    final ObjectMapper json = new ObjectMapper();

    MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b) {
        return b.header("X-Client-Id", "st-1").header("X-Client-Secret", StationAuth.DEMO_SECRET)
                .header(SyncController.UP_HEADER, "VILLARICA");
    }

    JsonNode manifest() throws Exception {
        return json.readTree(mvc.perform(auth(get("/sync/manifest"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void withoutSecret_returns401() throws Exception {
        mvc.perform(get("/sync/manifest")).andExpect(status().isUnauthorized());
        mvc.perform(get("/sync/manifest").header("X-Client-Id", "st-1").header("X-Client-Secret", "nope"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/sync/manifest").header("X-Client-Id", " ").header("X-Client-Secret", StationAuth.DEMO_SECRET))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/sync/data")).andExpect(status().isUnauthorized());
    }

    @Test
    void dataHashAndSignature_matchServedBytes() throws Exception {
        JsonNode data = manifest().get("data");
        byte[] body = mvc.perform(auth(get("/sync/data"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals(sha256Hex(body), data.get("sha256").asText());
        assertTrue(verify(body, data.get("signature").asText()));
    }

    @Test
    void savedProduct_changesDataVersion() throws Exception {
        String before = manifest().get("data").get("version").asText();
        repo.saveProduct(new Product("SYNC-1", "SYNC", null, null, null, null, 3, null, null, null, null));
        assertNotEquals(before, manifest().get("data").get("version").asText());
    }

    @Test
    void dataPairedByVersion_survivesWriteBetweenCalls() throws Exception {
        JsonNode old = manifest().get("data");
        repo.saveProduct(new Product("SYNC-2", "SYNC", null, null, null, null, 3, null, null, null, null));
        byte[] oldBody = mvc.perform(auth(get("/sync/data")).param("version", old.get("version").asText()))
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals(old.get("sha256").asText(), sha256Hex(oldBody));
        JsonNode fresh = manifest().get("data");
        byte[] newBody = mvc.perform(auth(get("/sync/data"))).andReturn().getResponse().getContentAsByteArray();
        assertNotEquals(old.get("sha256").asText(), fresh.get("sha256").asText());
        assertEquals(fresh.get("sha256").asText(), sha256Hex(newBody));
    }

    @Test
    void manifestWithoutKnownUp_returns409() throws Exception {
        mvc.perform(get("/sync/manifest").header("X-Client-Id", "st-1").header("X-Client-Secret", StationAuth.DEMO_SECRET))
                .andExpect(status().isConflict());
        mvc.perform(get("/sync/manifest").header("X-Client-Id", "st-1").header("X-Client-Secret", StationAuth.DEMO_SECRET)
                .header(SyncController.UP_HEADER, "NOWHERE")).andExpect(status().isConflict());
    }

    @Test
    void outbox_keepsEachPalletOnce() throws Exception {
        String body = "{\"records\":[{\"kind\":\"pallet\",\"id\":\"000423600000000017\",\"json\":{\"epn\":\"52000\"}},"
                + "{\"kind\":\"\",\"id\":\"x\",\"json\":{}}]}";
        for (int i = 0; i < 2; i++) {
            JsonNode answer = json.readTree(mvc.perform(auth(post("/sync/outbox")).contentType("application/json")
                    .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertEquals("000423600000000017", answer.get("accepted").get(0).asText());
            assertEquals(1, answer.get("rejected").size());
        }
        mvc.perform(get("/admin/transactions")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("000423600000000017")));
    }

    @Test
    void statusWithoutStationId_returns400() throws Exception {
        mvc.perform(auth(post("/sync/status")).contentType("application/json").content("{\"moduleVersion\":\"v1\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void module_nullUntilPublished_thenServedAndSigned() throws Exception {
        assertTrue(manifest().get("module").isNull());
        catalog.publish("v1");
        JsonNode module = manifest().get("module");
        assertEquals("v1", module.get("version").asText());
        assertEquals(1, module.get("releaseSeq").asInt());
        byte[] zip = mvc.perform(auth(get(module.get("url").asText()))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals(sha256Hex(zip), module.get("sha256").asText());
        assertTrue(verify(zip, module.get("signature").asText()));
        mvc.perform(auth(get("/sync/module/nope"))).andExpect(status().isNotFound());
    }

    @Test
    void status_isStoredAndShownOnReleasesPage() throws Exception {
        mvc.perform(auth(post("/sync/status")).contentType("application/json")
                        .content("{\"stationId\":\"st-77\",\"moduleVersion\":\"v1\",\"lastResult\":\"ok\",\"at\":\"2026-01-01T00:00:00Z\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/admin/releases")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("st-77")));
    }

    static String sha256Hex(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    static boolean verify(byte[] bytes, String signatureB64) throws Exception {
        String pem = Files.readString(Path.of("keys/ed25519-public-key.pem"), StandardCharsets.UTF_8)
                .replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
        Signature s = Signature.getInstance("Ed25519");
        s.initVerify(key);
        s.update(MessageDigest.getInstance("SHA-256").digest(bytes));
        return s.verify(Base64.getDecoder().decode(signatureB64));
    }
}
