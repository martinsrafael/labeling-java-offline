package com.boarshead.live.module.print;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LabelSizeTest {

    @Test
    void fourByFiveIsFourInchesWideAndFiveTall() {
        Label label = new Label("box", "Box", "box", "4 × 5 in",
                List.of(new LabelItem("Lot", 5, 5, null, null, "M", false, null, null)), null, null, null, null, null);

        assertEquals(true, LabelRenderer.render(label, Map.of()).startsWith("^XA^CI27^PW1200^LL1500"));
    }

    @Test
    void sizeTextCarriesItsMeasures() {
        assertArrayEquals(new double[] {2.25, 1.5}, LabelSpec.inches("2.25 × 1.5 in"));
        assertEquals(675, LabelSpec.widthDots("2.25 × 1.5 in", 300));
        assertEquals(450, LabelSpec.heightDots("2.25 × 1.5 in", 300));
    }

    @Test
    void sizeOutsideTheRangeOrMisspelledIsUnknown() {
        assertNull(LabelSpec.inches("0.5 × 3 in"));
        assertNull(LabelSpec.inches("4 × 13 in"));
        assertNull(LabelSpec.inches("4 x 3 in"));
        assertNull(LabelSpec.inches(null));
    }

    @Test
    void a203DpiPrinterGetsTheSameLabelInFewerDots() {
        Label label = new Label("box", "Box", "box", "4 × 5 in", List.of(), null, null, null, null, null);
        assertEquals(true, LabelRenderer.render(label, Map.of(), 203, "E:TT0003M_.TTF").startsWith("^XA^CI27^PW812^LL1015"));
    }

    @Test
    void font0UsesThePrintersBuiltInFont() {
        Label label = new Label("box", "Box", "box", "4 × 5 in",
                List.of(new LabelItem("Lot", 5, 5, null, null, "M", false, null, null)), null, null, null, null, null);
        String zpl = LabelRenderer.render(label, Map.of("Lot", "L1"), 300, "0");
        assertEquals(true, zpl.contains("^A0N,"), zpl);
        assertEquals(false, zpl.contains("TT0003M_"), zpl);
    }
}
