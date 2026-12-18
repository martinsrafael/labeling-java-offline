package com.boarshead.live.kernel.hardware;

import com.boarshead.live.kernel.state.SerialSettings;

public final class PrintOffset {

    private PrintOffset() {
    }

    // ^LS counts a positive shift to the left, so moving right is sent negative; ^LT is positive downwards.
    // Sent even when 0: the printer keeps the last ^LS and ^LT it was given.
    public static String apply(String zpl, SerialSettings printer) {
        if (printer == null) {
            return zpl;
        }
        return zpl.replace("^XA", "^XA^LS" + -printer.shiftRightDots() + "^LT" + printer.shiftDownDots());
    }

    // Ticks every 10 dots, numbered every 100, across a 4.16 in head and down 2 in.
    public static String ruler(int dpi) {
        int width = (int) Math.round(4.16 * dpi);
        int height = 2 * dpi;
        int across = dpi / 2;
        int down = 2 * dpi;
        StringBuilder zpl = new StringBuilder("^XA^CI27^PW").append(width).append("^LL").append(height);
        zpl.append("^FO0,").append(across).append("^GB").append(width).append(",2,2^FS");
        for (int x = 0; x < width; x += 10) {
            int tick = x % 100 == 0 ? 50 : x % 50 == 0 ? 35 : 20;
            zpl.append("^FO").append(x).append(',').append(across - tick).append("^GB2,").append(tick).append(",2^FS");
            if (x % 100 == 0) {
                zpl.append("^FO").append(x + 4).append(',').append(across + 8).append("^A0N,28,28^FD").append(x)
                        .append("^FS");
            }
        }
        zpl.append("^FO").append(down).append(",0^GB2,").append(height).append(",2^FS");
        for (int y = 0; y < height; y += 10) {
            int tick = y % 100 == 0 ? 50 : y % 50 == 0 ? 35 : 20;
            zpl.append("^FO").append(down - tick).append(',').append(y).append("^GB").append(tick).append(",2,2^FS");
            if (y % 100 == 0 && y > 0) {
                zpl.append("^FO").append(down + 8).append(',').append(y + 4).append("^A0N,28,28^FD").append(y)
                        .append("^FS");
            }
        }
        return zpl.append("^XZ").toString();
    }
}
