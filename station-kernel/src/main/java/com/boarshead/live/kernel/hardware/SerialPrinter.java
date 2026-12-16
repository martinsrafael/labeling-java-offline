package com.boarshead.live.kernel.hardware;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Sends raw ZPL to the printer's COM port. Like the Node POC, success means the bytes were handed over,
 * not that the label physically came out.
 */
final class SerialPrinter implements LabelPrinter {

    // Jobs select ^CI27 (Code Page 1252), so bytes must be single-byte, not UTF-8.
    static final Charset ZPL_CHARSET = StandardCharsets.ISO_8859_1;

    private static final int WRITE_TIMEOUT_MS = 15_000;
    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(15);

    private final String portSpec;
    private final int baudRate;
    private final SerialFraming framing;
    private final FlowControl flowControl;

    SerialPrinter(String portSpec, int baudRate, SerialFraming framing, FlowControl flowControl) {
        this.portSpec = portSpec;
        this.baudRate = baudRate;
        this.framing = framing;
        this.flowControl = flowControl;
    }

    // Opens the port per job, as the Node POC does, so the printer port is free between prints.
    @Override
    public synchronized void send(String zpl) throws IOException, InterruptedException {
        try (WindowsSerialPort port = WindowsSerialPort.open(SerialPorts.resolve(portSpec), baudRate,
                framing, flowControl, 1000, WRITE_TIMEOUT_MS)) {
            byte[] data = zpl.getBytes(ZPL_CHARSET);
            int offset = 0;
            while (offset < data.length) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Serial print interrupted");
                }
                int written = port.write(data, offset, data.length - offset);
                if (written <= 0) {
                    throw new IOException("write to " + port.name() + " failed after "
                            + offset + " of " + data.length + " bytes (printer off, or flow control mismatch?)");
                }
                offset += written;
            }
            long deadline = System.nanoTime() + DRAIN_TIMEOUT.toNanos();
            while (port.bytesAwaitingWrite() > 0) {
                if (System.nanoTime() > deadline) {
                    throw new IOException(port.bytesAwaitingWrite() + " bytes still not sent to "
                            + port.name() + " after " + DRAIN_TIMEOUT.toSeconds() + "s");
                }
                Thread.sleep(20);
            }
        }
    }
}
