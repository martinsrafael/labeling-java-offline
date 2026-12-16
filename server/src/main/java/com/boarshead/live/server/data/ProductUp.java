package com.boarshead.live.server.data;

import java.util.List;
import java.util.Map;

// A row means the product is packed at that UP; overrides replace master values there.
public record ProductUp(String id, String epn, String up, Map<String, String> overrides) {

    public static final List<String> OVERRIDABLE =
            List.of("shelfLifeDays", "caseToPiece", "casePerPallet", "boxTare", "target");
    public static final List<String> WHOLE_NUMBERS = List.of("shelfLifeDays", "caseToPiece", "casePerPallet");

    public ProductUp {
        overrides = overrides == null ? Map.of() : Map.copyOf(overrides);
    }

    public static ProductUp of(String epn, String up, Map<String, String> overrides) {
        return new ProductUp(epn + "|" + up, epn, up, overrides);
    }
}
