package com.boarshead.live.api;

import java.io.IOException;

public interface Hardware {
    ScaleReading scale();

    PrinterState printer();

    void print(String zpl) throws IOException;
}
