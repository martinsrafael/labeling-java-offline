package com.boarshead.live.module.print;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LabelGraphicTest {

    // 16 x 8 dots: a black row, a half-black row, then six white rows.
    private static final LabelImage MARK = new LabelImage("IM1", "USDA", 16, 8,
            Base64.getEncoder().encodeToString(new byte[] {-1, -1, -1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}));

    @Test
    void sameSizeKeepsEveryDot() {
        assertArrayEquals(MARK.rows(), LabelGraphic.scale(MARK, 16, 8));
    }

    @Test
    void doublingRepeatsEachDot() {
        byte[] big = LabelGraphic.scale(MARK, 32, 16);

        assertEquals(64, big.length);
        assertArrayEquals(new byte[] {-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, 0, 0, -1, -1, 0, 0}, java.util.Arrays.copyOf(big, 16));
    }

    @Test
    void writesACompressedGraphicField() {
        assertEquals("^GFA,16,16,2,!FF,,:::::", LabelGraphic.zpl(MARK, 16, 8));
    }

    @Test
    void longRunsUseRepeatCounts() {
        assertEquals("A" + "gJ0" + "1", LabelGraphic.compress("A" + "0".repeat(24) + "1"));
        assertEquals("hF", LabelGraphic.compress("F".repeat(40) + "0").substring(0, 2));
        assertEquals("12" + ",", LabelGraphic.compress("12000000"));
    }

    @Test
    void imageItemPrintsAtItsWidthOnTheLabel() {
        Label label = new Label("box", "Box", "box", "4 × 3 in",
                List.of(new LabelItem("image:IM1", 50, 10, 10, null, "M", false, null, null)), null, null, null, List.of(MARK), null);

        String zpl = LabelRenderer.render(label, Map.of());

        assertEquals(true, zpl.startsWith("^XA^CI27^PW1200^LL900^FO600,90^GFA,900,900,15,"), zpl);
    }

    @Test
    void previewPictureIsAOneBitBmp() {
        String uri = LabelGraphic.bmpDataUri(MARK);

        assertEquals(true, uri.startsWith("data:image/bmp;base64,Qk"), uri);
        assertEquals(62 + 4 * 8, Base64.getDecoder().decode(uri.substring(uri.indexOf(',') + 1)).length);
    }
}
