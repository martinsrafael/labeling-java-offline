package com.boarshead.live.server.data;

import java.math.BigDecimal;

public record LabelSize(String name, BigDecimal width, BigDecimal height) {

    public static LabelSize of(BigDecimal width, BigDecimal height) {
        BigDecimal w = width.stripTrailingZeros();
        BigDecimal h = height.stripTrailingZeros();
        return new LabelSize(w.toPlainString() + " × " + h.toPlainString() + " in", w, h);
    }
}
