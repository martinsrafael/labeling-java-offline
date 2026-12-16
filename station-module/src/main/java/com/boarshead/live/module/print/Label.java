package com.boarshead.live.module.print;

import java.util.List;

public record Label(String id, String name, String type, String size, List<LabelItem> layout, List<CustomField> customFields,
             LinkScope products, LinkScope plants, List<LabelImage> images, String direction) {

    public Label {
        layout = layout == null ? List.of() : layout;
        customFields = customFields == null ? List.of() : customFields;
        products = products == null ? LinkScope.ALL : products;
        plants = plants == null ? LinkScope.ALL : plants;
        images = images == null ? List.of() : images;
        direction = direction == null ? "horizontal" : direction;
    }

    public boolean vertical() {
        return "vertical".equals(direction);
    }

    public boolean pallet() {
        return "pallet".equals(type);
    }
}
