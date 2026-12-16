package com.boarshead.live.module.print;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record LabelItem(String field, int x, int y, Integer w, Integer h, String size, boolean bold, String bg,
                        Integer rotation) {

    // Older saved designs call the 2D item "QR code", and the server syncs stored designs as they are.
    public LabelItem {
        if ("QR code".equals(field)) {
            field = "2D barcode";
        }
    }

    // Degrees clockwise: 0, 90, 180 or 270.
    public int turn() {
        return rotation == null ? 0 : rotation;
    }
}
