package com.boarshead.live.kernel.hardware;

import com.boarshead.live.kernel.state.SerialSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrintOffsetTest {

    private static SerialSettings shifted(int right, int down) {
        return new SerialSettings("COM4", 9600, "8N1", "", "none", 1000, right, down);
    }

    @Test
    void zeroShiftIsStillSentSoAnOldShiftOnThePrinterIsCleared() {
        String zpl = "^XA^FO10,10^FDx^FS^XZ";
        assertEquals("^XA^LS0^LT0^FO10,10^FDx^FS^XZ", PrintOffset.apply(zpl, shifted(0, 0)));
        assertEquals(zpl, PrintOffset.apply(zpl, null));
    }

    @Test
    void movingRightIsANegativeLabelShift() {
        assertEquals("^XA^LS-60^LT-8^FO10,10^FDx^FS^XZ", PrintOffset.apply("^XA^FO10,10^FDx^FS^XZ", shifted(60, -8)));
        assertEquals("^XA^LS25^LT0^XZ", PrintOffset.apply("^XA^XZ", shifted(-25, 0)));
    }

    @Test
    void everyLabelInTheJobIsShifted() {
        assertEquals("^XA^LS-5^LT3^XZ^XA^LS-5^LT3^XZ", PrintOffset.apply("^XA^XZ^XA^XZ", shifted(5, 3)));
    }

    @Test
    void rulerIsOneLabelNumberedEvery100Dots() {
        String ruler = PrintOffset.ruler(300);
        assertTrue(ruler.startsWith("^XA^CI27^PW1248^LL600"));
        assertTrue(ruler.endsWith("^XZ"));
        assertTrue(ruler.contains("^FD0^FS") && ruler.contains("^FD1200^FS") && ruler.contains("^FD500^FS"));
    }
}
