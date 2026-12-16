package com.boarshead.live.kernel.hardware;

import java.util.Locale;

/** Data bits, parity and stop bits in the usual short form, e.g. {@code 8N1} or {@code 7E1}. */
record SerialFraming(int dataBits, char parity, int stopBits) {

    static final SerialFraming DEFAULT = new SerialFraming(8, 'N', 1);

    static SerialFraming parse(String value) {
        String v = value.strip().toUpperCase(Locale.ROOT);
        if (!v.matches("[5-8][NEOMS][12]")) {
            throw new IllegalArgumentException("serial framing must look like 8N1 or 7E1 (data bits, N/E/O/M/S parity, stop bits), got: " + value);
        }
        return new SerialFraming(v.charAt(0) - '0', v.charAt(1), v.charAt(2) - '0');
    }

    @Override
    public String toString() {
        return "" + dataBits + parity + stopBits;
    }
}
