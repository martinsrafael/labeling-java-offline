package com.boarshead.live.kernel.hardware;

import java.io.IOException;

interface LabelPrinter {

    void send(String zpl) throws IOException, InterruptedException;
}
