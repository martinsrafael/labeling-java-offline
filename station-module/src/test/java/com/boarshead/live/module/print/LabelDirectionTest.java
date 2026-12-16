package com.boarshead.live.module.print;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LabelDirectionTest {

    private static Label label(String direction, LabelItem item) {
        return new Label("box", "Box", "box", "4 × 6 in", List.of(item), null, null, null, null, direction);
    }

    private static LabelItem lot(Integer rotation) {
        return new LabelItem("Lot", 10, 10, null, null, "M", false, null, rotation);
    }

    @Test
    void itemWithoutRotationPrintsAsBefore() {
        String zpl = LabelRenderer.render(label(null, lot(null)), Map.of("Lot", "L1"));

        assertEquals("^XA^CI27^PW1200^LL1800^FT120,225^A@N,53,53,E:TT0003M_.TTF^FDL1^FS^XZ", zpl);
    }

    @Test
    void boldTextPrintsTwiceTwoDotsApart() {
        LabelItem bold = new LabelItem("Lot", 10, 10, null, null, "M", true, null, null);
        String zpl = LabelRenderer.render(label(null, bold), Map.of("Lot", "L1"));

        assertEquals("^XA^CI27^PW1200^LL1800^FT120,225^A@N,53,53,E:TT0003M_.TTF^FDL1^FS"
                + "^FT122,225^A@N,53,53,E:TT0003M_.TTF^FDL1^FS^XZ", zpl);
    }

    @Test
    void turnedTextKeepsItsCornerAndReadsDownTheLabel() {
        String zpl = LabelRenderer.render(label(null, lot(90)), Map.of("Lot", "L1"));

        assertEquals("^XA^CI27^PW1200^LL1800^FT128,180^A@R,53,53,E:TT0003M_.TTF^FDL1^FS^XZ", zpl);
    }

    @Test
    void upsideDownTextEndsAtItsLeftEdge() {
        String zpl = LabelRenderer.render(label(null, lot(180)), Map.of("Lot", "L1"));

        assertEquals("^XA^CI27^PW1200^LL1800^FT179,188^A@I,53,53,E:TT0003M_.TTF^FDL1^FS^XZ", zpl);
    }

    @Test
    void verticalLabelIsDesignedLyingDownAndPrintedAQuarterTurn() {
        String zpl = LabelRenderer.render(label("vertical", lot(null)), Map.of("Lot", "L1"));

        // Design is 1800 wide and 1200 tall: left 180, top 120, font 79, so the turned text starts 1200-120-79 across.
        assertEquals("^XA^CI27^PW1200^LL1800^FT1013,180^A@R,79,79,E:TT0003M_.TTF^FDL1^FS^XZ", zpl);
    }

    @Test
    void turnedBarcodeTurnsItsBarsAndItsTextLine() {
        LabelItem bar = new LabelItem("Barcode", 10, 10, 50, 10, "M", false, null, 90);

        String zpl = LabelRenderer.render(label(null, bar), Map.of("Barcode", "(01)90012345678908"));

        assertTrue(zpl.contains("^BCR,148,"), zpl);
        assertTrue(zpl.contains("^FT125,332^A@R,31,31,E:TT0003M_.TTF^FD(01)90012345678908^FS"), zpl);
    }

    @Test
    void imageIsTurnedClockwise() {
        byte[] rows = new byte[8];
        rows[0] = (byte) 0xFF;
        LabelImage image = new LabelImage("IM1", "bar", 8, 8, Base64.getEncoder().encodeToString(rows));

        byte[] turned = LabelGraphic.turn(image, 90).rows();

        for (byte row : turned) {
            assertEquals((byte) 0x01, row);
        }
    }

    @Test
    void numberedTextSizeIsInPoints() {
        LabelItem item = new LabelItem("Lot", 10, 10, null, null, "12", false, null, null);

        assertEquals("^XA^CI27^PW1200^LL1800^FT120,222^A@N,50,50,E:TT0003M_.TTF^FDL1^FS^XZ",
                LabelRenderer.render(label(null, item), Map.of("Lot", "L1")));
    }

    @Test
    void distributedByFitsAFourInchLabelAtEightPoints() {
        LabelItem item = new LabelItem("Distributed by", 2, 10, null, null, "8", false, null, null);
        String text = "Distributed By: Frank Brunckhorst Co., NY,NY 11206-3886";

        String zpl = LabelRenderer.render(label(null, item), Map.of("Distributed by", text));

        assertTrue(zpl.contains("^A@N,33,33,E:TT0003M_.TTF^FD" + text + "^FS"), zpl);
    }
}
