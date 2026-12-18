package com.boarshead.live.api;

import java.io.IOException;

public interface Hardware {
    ScaleReading scale();

    PrinterState printer();

    void print(String zpl) throws IOException;

    // Print head resolution in dots per inch: 203 or 300.
    default int printerDpi() {
        return 300;
    }

    // Font for label text: a TrueType file on the printer, such as "E:TT0003M_.TTF", or "0" for Zebra's built-in font 0.
    default String printerFont() {
        return "E:TT0003M_.TTF";
    }
}
