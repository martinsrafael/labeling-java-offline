package com.boarshead.live.server.data;

public record ProductAllergen(String id, String epn, String allergen) {

    public static ProductAllergen of(String epn, String allergen) {
        return new ProductAllergen(epn + ":" + allergen, epn, allergen);
    }
}
