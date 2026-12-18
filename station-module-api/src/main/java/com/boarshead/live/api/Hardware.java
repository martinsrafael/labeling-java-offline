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
}
