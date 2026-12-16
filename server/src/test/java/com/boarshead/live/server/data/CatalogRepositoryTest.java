package com.boarshead.live.server.data;

import com.boarshead.live.server.labels.Product;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogRepositoryTest {

    @TempDir
    Path dir;
    CatalogRepository repo;

    @BeforeEach
    void open() {
        repo = new CatalogRepository(new Db(dir.resolve("test.db")));
    }

    static Product product(String epn) {
        return new Product(epn, "ITEM " + epn, "10042421162766", "Active", false, "LB", 21, 6, 96,
                new BigDecimal("2"), new BigDecimal("6.02"));
    }

    @Test
    void saveProduct_bumpsDataVersion() {
        assertEquals(1, repo.dataVersion());
        repo.saveProduct(product("A1"));
        assertEquals(2, repo.dataVersion());
        assertEquals("ITEM A1", repo.product("A1").orElseThrow().description());
    }

    @Test
    void deleteProduct_removesAndBumps() {
        repo.saveProduct(product("A1"));
        long before = repo.dataVersion();
        repo.deleteProduct("A1");
        assertTrue(repo.product("A1").isEmpty());
        assertEquals(before + 1, repo.dataVersion());
    }

    @Test
    void labelSizeChanges_keepDataVersion() {
        long version = repo.dataVersion();
        LabelSize size = LabelSize.of(new BigDecimal("4"), new BigDecimal("6"));
        repo.saveLabelSize(size);
        repo.deleteLabelSize(size.name());
        assertEquals(version, repo.dataVersion());
    }

    static JsonNode table(JsonNode snapshot, String name) {
        for (JsonNode t : snapshot.get("tables")) {
            if (t.get("name").asText().equals(name)) {
                return t.get("rows");
            }
        }
        throw new AssertionError("no table " + name);
    }

    @Test
    void snapshotJson_holdsOnlyTheUpsOwnRows() throws Exception {
        new Seed(repo).ifEmpty();
        repo.saveProduct(product("NOWHERE-1"));
        repo.setProductUps("A1", java.util.List.of(ProductUp.of("A1", "DELPHOS", java.util.Map.of("boxTare", "1.5"))));
        repo.saveProduct(product("A1"));
        JsonNode snapshot = new ObjectMapper().readTree(repo.snapshotJson("DELPHOS"));
        assertEquals(repo.dataVersion() + "-DELPHOS", snapshot.get("version").asText());
        JsonNode products = table(snapshot, "products");
        assertTrue(products.size() >= 2);
        for (JsonNode row : products) {
            assertTrue(!row.get("key").asText().equals("NOWHERE-1"));
            if (row.get("key").asText().equals("A1")) {
                assertEquals("1.5", row.get("json").get("boxTare").asText());
            }
        }
        assertTrue(table(snapshot, "labels").size() >= 2);
        assertEquals(1, table(snapshot, "plants").size());
        assertEquals("DELPHOS", table(snapshot, "plants").get(0).get("key").asText());
        JsonNode elsewhere = new ObjectMapper().readTree(repo.snapshotJson("VILLARICA"));
        for (JsonNode row : table(elsewhere, "products")) {
            assertTrue(!row.get("key").asText().equals("A1"));
        }
    }

    @Test
    void seed_loadsSeedFiles_once() {
        new Seed(repo).ifEmpty();
        int products = repo.products().size();
        long version = repo.dataVersion();
        assertTrue(products >= 2);
        new Seed(repo).ifEmpty();
        assertEquals(products, repo.products().size());
        assertEquals(version, repo.dataVersion());
    }

    @Test
    void snapshotJson_isConsistentUnderConcurrentWrites() throws Exception {
        Thread writer = new Thread(() -> {
            for (int i = 0; i < 200; i++) {
                repo.saveProduct(product("W" + i));
                repo.setProductUps("W" + i, java.util.List.of(ProductUp.of("W" + i, "U1", java.util.Map.of())));
            }
        });
        writer.start();
        ObjectMapper mapper = new ObjectMapper();
        while (writer.isAlive()) {
            JsonNode snapshot = mapper.readTree(repo.snapshotJson("U1"));
            long version = Long.parseLong(snapshot.get("version").asText().replace("-U1", ""));
            long packed = table(snapshot, "products").size();
            // each product takes two writes; a snapshot between them has the product saved but not yet packed
            assertTrue(version == 2 * packed + 1 || version == 2 * packed + 2, version + " with " + packed);
        }
        writer.join();
    }

    @Test
    void createProduct_failsOnDuplicateAndKeepsVersion() {
        repo.createProduct(product("A1"));
        long version = repo.dataVersion();
        assertThrows(AlreadyExistsException.class, () -> repo.createProduct(product("A1")));
        assertEquals(version, repo.dataVersion());
    }

    @Test
    void deleteProductAlsoRemovesItsAllergenLinks() {
        repo.saveAllergen(new Allergen("MILK", "Milk"));
        repo.saveProduct(product("A1"));
        repo.setProductAllergens("A1", java.util.List.of("MILK"));
        repo.deleteProduct("A1");
        assertTrue(repo.productAllergens().isEmpty());
    }

    @Test
    void productAtAppliesTheUpsOverrides() {
        repo.saveProduct(product("A1"));
        repo.setProductUps("A1", java.util.List.of(ProductUp.of("A1", "DELPHOS", java.util.Map.of("boxTare", "1.5"))));
        assertEquals(0, new BigDecimal("1.5").compareTo(repo.productAt("A1", "DELPHOS").orElseThrow().boxTare()));
        assertTrue(repo.productAt("A1", "ELSEWHERE").isEmpty());
    }
}
