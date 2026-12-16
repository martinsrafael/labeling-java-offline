package com.boarshead.live.server.data;

import com.boarshead.live.server.labels.Label;
import com.boarshead.live.server.labels.Plant;
import com.boarshead.live.server.labels.Product;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class Seed {

    private final CatalogRepository repo;
    private final ObjectMapper mapper = new ObjectMapper();

    public Seed(CatalogRepository repo) {
        this.repo = repo;
    }

    public void ifEmpty() {
        allergensIfEmpty();
        labelSizesIfEmpty();
        if (!repo.products().isEmpty() || !repo.labels().isEmpty() || !repo.plants().isEmpty()) {
            productUpsIfEmpty();
            return;
        }
        try {
            List<Label> labels = new ArrayList<>();
            for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath:seed/labels/*.json")) {
                try (InputStream in = file.getInputStream()) {
                    labels.add(mapper.readValue(in, Label.class));
                }
            }
            repo.seed(read("seed/products.json", new TypeReference<List<Product>>() { }), labels,
                    read("seed/plants.json", new TypeReference<List<Plant>>() { }));
            productUpsIfEmpty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Without rows here no station would receive a product, so a first start packs everything everywhere.
    private void productUpsIfEmpty() {
        if (!repo.productUps().isEmpty()) {
            return;
        }
        List<Product> products = repo.products();
        List<Plant> plants = repo.plants();
        List<ProductUp> rows = new ArrayList<>();
        for (int i = 0; i < products.size(); i++) {
            for (int k = 0; k < plants.size(); k++) {
                boolean skipped = k > 0 && (i + k) % 5 == 0;
                if (!skipped) {
                    rows.add(ProductUp.of(products.get(i).epn(), plants.get(k).code(),
                            i == 1 && k == 0 ? Map.of("boxTare", "1.125", "shelfLifeDays", "38") : Map.of()));
                }
            }
        }
        repo.seedProductUps(rows);
    }

    private void labelSizesIfEmpty() {
        if (!repo.labelSizes().isEmpty()) {
            return;
        }
        for (int[] s : new int[][] {{4, 2}, {4, 3}, {4, 5}, {4, 6}, {5, 3}}) {
            repo.saveLabelSize(LabelSize.of(BigDecimal.valueOf(s[0]), BigDecimal.valueOf(s[1])));
        }
    }

    private void allergensIfEmpty() {
        if (!repo.allergens().isEmpty()) {
            return;
        }
        try {
            JsonNode seed = read("seed/allergens.json", new TypeReference<JsonNode>() { });
            List<Allergen> allergens = mapper.convertValue(seed.get("allergens"), new TypeReference<List<Allergen>>() { });
            List<ProductAllergen> links = new ArrayList<>();
            for (JsonNode l : seed.get("links")) {
                links.add(ProductAllergen.of(l.get("epn").asText(), l.get("allergen").asText()));
            }
            repo.seedAllergens(allergens, links);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private <T> T read(String path, TypeReference<T> type) throws IOException {
        try (InputStream in = Seed.class.getClassLoader().getResourceAsStream(path)) {
            return mapper.readValue(in, type);
        }
    }
}
