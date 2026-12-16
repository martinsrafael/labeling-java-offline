package com.boarshead.live.module.print;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LabelFontTest {

    @Test
    void widthsAreHelveticasFromTheArimoFile() {
        // Arimo: 2048 units per em, "A" 1366 and space 569, the same as Helvetica's 667 and 278 per 1000.
        assertEquals(1366, LabelFont.TEXT.width("A", 2048));
        assertEquals(1366 + 569, LabelFont.TEXT.width("A ", 2048));
    }

    @Test
    void fitCutsAtWholeCharacters() {
        String text = "Distributed By: Frank Brunckhorst Co.";
        String fitted = LabelFont.TEXT.fit(text, 33, 200);
        assertTrue(text.startsWith(fitted) && LabelFont.TEXT.width(fitted, 33) <= 200);
        assertTrue(LabelFont.TEXT.width(text.substring(0, fitted.length() + 1), 33) > 200);
    }

    @Test
    void baselineMatchesALineBoxOneEmTall() {
        // (2048 - 1854 - 434) / 2 + 1854 = 1734 units below the top of the line box.
        assertEquals(Math.round(1734 * 53 / 2048.0), LabelFont.TEXT.baseline(53));
    }

    @Test
    void printsWithThePrintersOwnFont() {
        assertEquals("E:TT0003M_.TTF", LabelFont.TEXT.file());
    }
}
