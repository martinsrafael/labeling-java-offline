package com.boarshead.live.kernel.state;

public record SerialSettings(String port, int baud, String framing, String delimiter, String flowControl,
                             int readTimeoutMs, int shiftRightDots, int shiftDownDots, int dpi, String font) {

    public static final int DEFAULT_READ_TIMEOUT_MS = 1000;
    public static final int MIN_READ_TIMEOUT_MS = 50;
    public static final int MAX_READ_TIMEOUT_MS = 10_000;
    public static final int MAX_SHIFT_RIGHT_DOTS = 400;
    // ^LT only moves the label 120 dot rows either way.
    public static final int MAX_SHIFT_DOWN_DOTS = 120;
    public static final int DEFAULT_DPI = 300;
    public static final String SWISS_721 = "E:TT0003M_.TTF";
    public static final String FONT_0 = "0";

    // Settings saved before a field existed load it as 0.
    public SerialSettings {
        if (readTimeoutMs <= 0) {
            readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
        }
        if (dpi != 203 && dpi != 300) {
            dpi = DEFAULT_DPI;
        }
        if (!FONT_0.equals(font)) {
            font = SWISS_721;
        }
    }

    public SerialSettings(String port, int baud, String framing, String delimiter, String flowControl,
                          int readTimeoutMs, int shiftRightDots, int shiftDownDots, int dpi) {
        this(port, baud, framing, delimiter, flowControl, readTimeoutMs, shiftRightDots, shiftDownDots, dpi, SWISS_721);
    }

    public SerialSettings(String port, int baud, String framing, String delimiter, String flowControl,
                          int readTimeoutMs, int shiftRightDots, int shiftDownDots) {
        this(port, baud, framing, delimiter, flowControl, readTimeoutMs, shiftRightDots, shiftDownDots, DEFAULT_DPI,
                SWISS_721);
    }

    public SerialSettings(String port, int baud, String framing, String delimiter, String flowControl,
                          int readTimeoutMs) {
        this(port, baud, framing, delimiter, flowControl, readTimeoutMs, 0, 0);
    }

    public SerialSettings(String port, int baud, String framing, String delimiter, String flowControl) {
        this(port, baud, framing, delimiter, flowControl, DEFAULT_READ_TIMEOUT_MS);
    }

    public static final SerialSettings DEFAULT = new SerialSettings("", 9600, "8N1", "CRLF", "none");
}
