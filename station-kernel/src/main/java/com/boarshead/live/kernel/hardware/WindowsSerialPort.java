package com.boarshead.live.kernel.hardware;


import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.util.Locale;
import java.util.Objects;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

final class WindowsSerialPort implements AutoCloseable {

    private static final int GENERIC_READ = 0x80000000;
    private static final int GENERIC_WRITE = 0x40000000;
    private static final int OPEN_EXISTING = 3;
    private static final int BINARY_MODE = 1;
    private static final int CHECK_PARITY = 1 << 1;
    private static final int CTS_OUTPUT_FLOW = 1 << 2;
    private static final int DTR_ENABLE = 1 << 4;
    private static final int CONTINUE_ON_XOFF = 1 << 7;
    private static final int XON_XOFF_OUTPUT = 1 << 8;
    private static final int XON_XOFF_INPUT = 1 << 9;
    private static final int RTS_ENABLE = 1 << 12;
    private static final int RTS_HANDSHAKE = 2 << 12;

    static final MemoryLayout DCB = MemoryLayout.structLayout(
            JAVA_INT.withName("length"), JAVA_INT.withName("baudRate"), JAVA_INT.withName("flags"),
            JAVA_SHORT.withName("reserved"), JAVA_SHORT.withName("xonLimit"), JAVA_SHORT.withName("xoffLimit"),
            JAVA_BYTE.withName("byteSize"), JAVA_BYTE.withName("parity"), JAVA_BYTE.withName("stopBits"),
            JAVA_BYTE.withName("xonChar"), JAVA_BYTE.withName("xoffChar"), JAVA_BYTE.withName("errorChar"),
            JAVA_BYTE.withName("eofChar"), JAVA_BYTE.withName("eventChar"), JAVA_SHORT.withName("reserved1"));
    static final MemoryLayout TIMEOUTS = MemoryLayout.structLayout(
            JAVA_INT.withName("readInterval"), JAVA_INT.withName("readMultiplier"),
            JAVA_INT.withName("readConstant"), JAVA_INT.withName("writeMultiplier"), JAVA_INT.withName("writeConstant"));
    static final MemoryLayout COMSTAT = MemoryLayout.structLayout(
            JAVA_INT.withName("flags"), JAVA_INT.withName("inputQueue"), JAVA_INT.withName("outputQueue"));

    private final WindowsNative api;
    private final String name;
    private final MemorySegment handle;
    private boolean closed;

    private WindowsSerialPort(WindowsNative api, String name, MemorySegment handle) {
        this.api = api;
        this.name = name;
        this.handle = handle;
    }

    static WindowsSerialPort open(String name, int baudRate, SerialFraming framing, FlowControl flowControl,
                                  int readTimeoutMs, int writeTimeoutMs) throws IOException {
        String path = devicePath(name);
        if (baudRate <= 0 || readTimeoutMs <= 0 || writeTimeoutMs <= 0) {
            throw new IllegalArgumentException("Serial baud rate and read/write timeouts must be positive");
        }
        WindowsNative api = WindowsNative.get();
        try (Arena arena = Arena.ofConfined()) {
            WindowsNative.Result result = api.createFile.call(WindowsNative.wideString(arena, path),
                    GENERIC_READ | GENERIC_WRITE, 0, MemorySegment.NULL, OPEN_EXISTING, 0, MemorySegment.NULL);
            if (result.value() == -1) {
                throw api.error("Cannot open " + name + "; check the port, driver and whether another program owns it",
                        result.error());
            }
            WindowsSerialPort port = new WindowsSerialPort(api, name, result.pointer());
            try {
                MemorySegment dcb = arena.allocate(DCB);
                configureDcb(dcb, baudRate, framing, flowControl);
                api.requireSuccess(api.setCommState.call(port.handle, dcb), "SetCommState " + name);
                MemorySegment timeouts = arena.allocate(TIMEOUTS);
                configureTimeouts(timeouts, readTimeoutMs, writeTimeoutMs);
                api.requireSuccess(api.setCommTimeouts.call(port.handle, timeouts), "SetCommTimeouts " + name);
                return port;
            } catch (IOException | RuntimeException | Error e) {
                try {
                    port.close();
                } catch (IOException closeError) {
                    e.addSuppressed(closeError);
                }
                throw e;
            }
        }
    }

    static String devicePath(String name) {
        if (!name.matches("(?i)COM[1-9][0-9]*")) {
            throw new IllegalArgumentException("Expected a Windows COM port such as COM6, got: " + name);
        }
        return "\\\\.\\" + name.toUpperCase(Locale.ROOT);
    }

    static void configureDcb(MemorySegment dcb, int baudRate, SerialFraming framing, FlowControl flowControl) {
        dcb.fill((byte) 0);
        dcb.set(JAVA_INT, 0, (int) DCB.byteSize());
        dcb.set(JAVA_INT, 4, baudRate);
        int flags = BINARY_MODE | DTR_ENABLE | CONTINUE_ON_XOFF;
        if (framing.parity() != 'N') {
            flags |= CHECK_PARITY;
        }
        flags |= switch (flowControl) {
            case NONE -> RTS_ENABLE;
            case XONXOFF -> RTS_ENABLE | XON_XOFF_OUTPUT | XON_XOFF_INPUT;
            case RTSCTS -> RTS_HANDSHAKE | CTS_OUTPUT_FLOW;
        };
        dcb.set(JAVA_INT, 8, flags);
        dcb.set(JAVA_SHORT, 14, (short) 128);
        dcb.set(JAVA_SHORT, 16, (short) 128);
        dcb.set(JAVA_BYTE, 18, (byte) framing.dataBits());
        dcb.set(JAVA_BYTE, 19, (byte) switch (framing.parity()) {
            case 'N' -> 0;
            case 'O' -> 1;
            case 'E' -> 2;
            case 'M' -> 3;
            case 'S' -> 4;
            default -> throw new IllegalArgumentException("Unsupported parity: " + framing.parity());
        });
        dcb.set(JAVA_BYTE, 20, (byte) (framing.stopBits() == 2 ? 2 : 0));
        dcb.set(JAVA_BYTE, 21, (byte) 0x11);
        dcb.set(JAVA_BYTE, 22, (byte) 0x13);
    }

    static void configureTimeouts(MemorySegment timeouts, int readTimeoutMs, int writeTimeoutMs) {
        timeouts.fill((byte) 0);
        // MAXDWORD in both fields makes ReadFile return on the first byte, with a bounded idle wait.
        timeouts.set(JAVA_INT, 0, -1);
        timeouts.set(JAVA_INT, 4, -1);
        timeouts.set(JAVA_INT, 8, readTimeoutMs);
        timeouts.set(JAVA_INT, 16, writeTimeoutMs);
    }

    synchronized int read(byte[] destination) throws IOException {
        requireOpen();
        if (destination.length == 0) {
            return 0;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(destination.length);
            MemorySegment count = arena.allocate(JAVA_INT);
            api.requireSuccess(api.readFile.call(handle, buffer, destination.length, count, MemorySegment.NULL),
                    "ReadFile " + name);
            int read = count.get(JAVA_INT, 0);
            checkCount(read, destination.length);
            MemorySegment.copy(buffer, JAVA_BYTE, 0, destination, 0, read);
            return read;
        }
    }

    synchronized int write(byte[] source, int offset, int length) throws IOException {
        requireOpen();
        Objects.checkFromIndexSize(offset, length, source.length);
        if (length == 0) {
            return 0;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(length);
            MemorySegment.copy(source, offset, buffer, JAVA_BYTE, 0, length);
            MemorySegment count = arena.allocate(JAVA_INT);
            api.requireSuccess(api.writeFile.call(handle, buffer, length, count, MemorySegment.NULL),
                    "WriteFile " + name);
            int written = count.get(JAVA_INT, 0);
            checkCount(written, length);
            return written;
        }
    }

    synchronized int bytesAwaitingWrite() throws IOException {
        requireOpen();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment errors = arena.allocate(JAVA_INT);
            MemorySegment status = arena.allocate(COMSTAT);
            api.requireSuccess(api.clearCommError.call(handle, errors, status), "ClearCommError " + name);
            int flags = errors.get(JAVA_INT, 0);
            if (flags != 0) {
                throw new IOException("Serial communication error on " + name + ": 0x" + Integer.toHexString(flags));
            }
            return status.get(JAVA_INT, 8);
        }
    }

    String name() {
        return name;
    }

    @Override
    public synchronized void close() throws IOException {
        if (!closed) {
            api.requireSuccess(api.closeHandle.call(handle), "CloseHandle " + name);
            closed = true;
        }
    }

    private void requireOpen() throws IOException {
        if (closed) {
            throw new IOException("Serial port is closed: " + name);
        }
    }

    private void checkCount(int count, int requested) throws IOException {
        if (count < 0 || count > requested) {
            throw new IOException("Invalid byte count from serial driver on " + name + ": " + count);
        }
    }
}
