package com.boarshead.live.kernel.hardware;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

interface PortOpener {

    @FunctionalInterface
    interface ScaleLink extends AutoCloseable {
        @Override
        void close();
    }

    boolean supported();

    List<SerialPorts.PortInfo> list() throws IOException;

    void check(String port) throws IOException;

    ScaleLink openScale(String port, int baud, SerialFraming framing, LineDelimiter delimiter, int readTimeoutMs,
                        Consumer<ScaleReader.ScaleEvent> listener);

    LabelPrinter printer(String port, int baud, SerialFraming framing, FlowControl flowControl);

    PortOpener WINDOWS = new PortOpener() {
        @Override
        public boolean supported() {
            return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        }

        @Override
        public List<SerialPorts.PortInfo> list() throws IOException {
            return supported() ? SerialPorts.list() : List.of();
        }

        @Override
        public void check(String port) throws IOException {
            SerialPorts.resolve(port);
        }

        @Override
        public ScaleLink openScale(String port, int baud, SerialFraming framing, LineDelimiter delimiter,
                                   int readTimeoutMs,
                                   Consumer<ScaleReader.ScaleEvent> listener) {
            ScaleReader reader = new ScaleReader(port, baud, framing, delimiter, readTimeoutMs, listener);
            reader.start();
            return reader::close;
        }

        @Override
        public LabelPrinter printer(String port, int baud, SerialFraming framing, FlowControl flowControl) {
            return new SerialPrinter(port, baud, framing, flowControl);
        }
    };
}
