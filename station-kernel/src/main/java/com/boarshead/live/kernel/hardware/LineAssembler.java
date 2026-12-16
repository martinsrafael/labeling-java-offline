package com.boarshead.live.kernel.hardware;


import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Turns the byte chunks a serial port delivers into complete lines. Not thread-safe. */
final class LineAssembler {

    // A scale streaming without the expected delimiter must still show up in the raw panel.
    static final int MAX_LINE_BYTES = 4096;

    private final LineDelimiter delimiter;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private int previous = -1;

    LineAssembler(LineDelimiter delimiter) {
        this.delimiter = delimiter;
    }

    List<byte[]> accept(byte[] data, int length) {
        List<byte[]> lines = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            byte b = data[i];
            switch (delimiter) {
                case LF -> appendOrEmit(b, b == '\n', lines);
                case CR -> appendOrEmit(b, b == '\r', lines);
                case AUTO -> appendOrEmit(b, b == '\r' || b == '\n', lines);
                case CRLF -> {
                    if (b == '\n' && previous == '\r') {
                        byte[] withCr = buffer.toByteArray();
                        buffer.reset();
                        lines.add(Arrays.copyOf(withCr, withCr.length - 1));
                    } else {
                        buffer.write(b);
                    }
                }
            }
            previous = b;
            if (buffer.size() >= MAX_LINE_BYTES) {
                lines.add(buffer.toByteArray());
                buffer.reset();
            }
        }
        return lines;
    }

    private void appendOrEmit(byte b, boolean isDelimiter, List<byte[]> lines) {
        if (!isDelimiter) {
            buffer.write(b);
        } else if (buffer.size() > 0) {
            lines.add(buffer.toByteArray());
            buffer.reset();
        }
    }
}
