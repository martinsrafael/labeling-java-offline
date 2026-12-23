package com.boarshead.live.kernel.hardware;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

// Zebra printers take raw ZPL on TCP port 9100. The setting is kept as "tcp:<host>:<port>" in the printer port.
final class NetworkPrinter implements LabelPrinter {

    static final String PREFIX = "tcp:";
    static final int DEFAULT_PORT = 9100;
    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int WRITE_TIMEOUT_MS = 15_000;

    private final String host;
    private final int port;
    private final int writeTimeoutMs;

    NetworkPrinter(String spec) {
        this(spec, WRITE_TIMEOUT_MS);
    }

    NetworkPrinter(String spec, int writeTimeoutMs) {
        this.writeTimeoutMs = writeTimeoutMs;
        String address = spec.substring(PREFIX.length()).strip();
        int colon = address.lastIndexOf(':');
        if (colon > 0) {
            host = address.substring(0, colon);
            try {
                port = Integer.parseInt(address.substring(colon + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("printer address port must be a number: " + address);
            }
        } else {
            host = address;
            port = DEFAULT_PORT;
        }
        if (host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalArgumentException("printer address must be <host> or <host>:<port>, got: " + address);
        }
    }

    static boolean isSpec(String value) {
        return value != null && value.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    String address() {
        return host + ":" + port;
    }

    void check() throws IOException {
        try (Socket socket = connect()) {
            socket.getOutputStream();
        }
    }

    // Connects per job, like the serial printer opens its port per job, so other tools can reach the printer between labels.
    @Override
    public synchronized void send(String zpl) throws IOException {
        try (Socket socket = connect()) {
            // Socket timeouts cover reads only; a printer that stops taking data would block the write forever.
            AtomicBoolean timedOut = new AtomicBoolean();
            Thread watchdog = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(writeTimeoutMs);
                    timedOut.set(true);
                    socket.close();
                } catch (InterruptedException | IOException ignored) {
                    // the write finished first
                }
            });
            try {
                OutputStream out = socket.getOutputStream();
                out.write(zpl.getBytes(SerialPrinter.ZPL_CHARSET));
                out.flush();
            } catch (IOException e) {
                if (timedOut.get()) {
                    throw new IOException("printer at " + address() + " stopped taking data for "
                            + writeTimeoutMs / 1000 + " s (paused, or out of paper?)", e);
                }
                throw e;
            } finally {
                watchdog.interrupt();
            }
        }
    }

    private Socket connect() throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw new IOException("printer at " + address() + " not reachable: " + e.getMessage(), e);
        }
    }
}
