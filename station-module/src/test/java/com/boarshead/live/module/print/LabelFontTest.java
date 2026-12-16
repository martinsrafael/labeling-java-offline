package com.boarshead.live.module.print;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LabelFontTest {

    @Test
    void widthsComeFromTheFontFile() {
        // Roboto Condensed Regular: 2048 units per em, "A" 1181, space 470.
        assertEquals(Math.round(1181 * 2048.0 / 2048), LabelFont.REGULAR.width("A", 2048));
        assertEquals(1181 + 470, LabelFont.REGULAR.width("A ", 2048));
        assertTrue(LabelFont.BOLD.width("FRENCH ONION", 60) > LabelFont.REGULAR.width("FRENCH ONION", 60));
    }

    @Test
    void fitCutsAtWholeCharacters() {
        String text = "Distributed By: Frank Brunckhorst Co.";
        String fitted = LabelFont.REGULAR.fit(text, 33, 200);
        assertTrue(text.startsWith(fitted) && LabelFont.REGULAR.width(fitted, 33) <= 200);
        assertTrue(LabelFont.REGULAR.width(text.substring(0, fitted.length() + 1), 33) > 200);
    }

    @Test
    void baselineMatchesALineBoxOneEmTall() {
        // (2048 - 1900 - 500) / 2 + 1900 = 1724 units below the top of the line box.
        assertEquals(Math.round(1724 * 53 / 2048.0), LabelFont.REGULAR.baseline(53));
    }

    @Test
    void downloadStoresTheWholeFileAsHex() {
        String job = LabelFont.REGULAR.download();
        assertTrue(job.startsWith("~DYE:LBLCOND,A,T,112600,,0001000000"), job.substring(0, 40));
        assertEquals("~DYE:LBLCOND,A,T,112600,,".length() + 2 * 112600, job.length());
        assertEquals("E:LBLCONDB.TTF", LabelFont.BOLD.file());
    }
}
