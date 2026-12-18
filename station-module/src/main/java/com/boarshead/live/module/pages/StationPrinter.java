package com.boarshead.live.module.pages;

import com.boarshead.live.api.Hardware;
import com.boarshead.live.module.print.LabelFont;
import com.boarshead.live.module.print.LabelSpec;

// A kernel older than this module lacks these settings; those stations have 300 dpi printers with Swiss 721.
final class StationPrinter {

    private StationPrinter() {
    }

    static int dpi(Hardware hardware) {
        try {
            return hardware.printerDpi();
        } catch (NoSuchMethodError e) {
            return LabelSpec.DEFAULT_DPI;
        }
    }

    static String font(Hardware hardware) {
        try {
            return hardware.printerFont();
        } catch (NoSuchMethodError e) {
            return LabelFont.TEXT.file();
        }
    }
}
