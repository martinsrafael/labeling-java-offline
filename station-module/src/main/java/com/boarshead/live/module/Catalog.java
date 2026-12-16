package com.boarshead.live.module;

import com.boarshead.live.api.SyncedData;
import com.boarshead.live.module.print.Label;
import com.boarshead.live.module.print.Plant;
import com.boarshead.live.module.print.Product;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record Catalog(List<Product> products, List<Label> labels, List<Plant> plants) {

    public static final class Reader {
        private final ObjectMapper json = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

        public Catalog read(SyncedData data) {
            return new Catalog(list(data.rowsJson("products"), new TypeReference<>() { }),
                    list(data.rowsJson("labels"), new TypeReference<>() { }),
                    list(data.rowsJson("plants"), new TypeReference<>() { }));
        }

        private <T> List<T> list(String raw, TypeReference<List<T>> type) {
            if (raw == null || raw.isBlank()) {
                return List.of();
            }
            try {
                return List.copyOf(json.readValue(raw, type));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    public Optional<Product> product(String epn) {
        return products.stream().filter(p -> p.epn().equals(epn)).findFirst();
    }

    public Optional<Label> label(String id) {
        return labels.stream().filter(l -> l.id().equals(id)).findFirst();
    }

    // The server sends a station one plants row: the UP chosen on its Setup page.
    public Optional<Plant> up() {
        return plants.stream().findFirst();
    }

    // Labels that may print this product here, the most specific first.
    public List<Label> labelsFor(String epn) {
        String up = up().map(Plant::code).orElse("");
        return labels.stream()
                .filter(l -> l.products().includes(epn) && l.plants().includes(up))
                .sorted(Comparator.comparingInt(Catalog::specificity).reversed().thenComparing(Label::id))
                .toList();
    }

    public List<Label> labelsFor(String epn, boolean pallet) {
        return labelsFor(epn).stream().filter(l -> l.pallet() == pallet).toList();
    }

    private static int specificity(Label l) {
        return (l.products().all() ? 0 : 2) + (l.plants().all() ? 0 : 1);
    }
}
