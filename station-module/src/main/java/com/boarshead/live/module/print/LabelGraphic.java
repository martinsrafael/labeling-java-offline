package com.boarshead.live.module.print;

import java.util.Base64;

/** Scales a one-bit picture and writes it as a ZPL graphic field. */
public final class LabelGraphic {

    private static final double BLACK_SHARE = 0.4;

    private LabelGraphic() {
    }

    public static String zpl(LabelImage image, int width, int height) {
        int rowBytes = (width + 7) / 8;
        byte[] rows = scale(image, width, height);
        StringBuilder data = new StringBuilder();
        String previous = null;
        for (int y = 0; y < height; y++) {
            String row = hex(rows, y * rowBytes, rowBytes);
            data.append(row.equals(previous) ? ":" : compress(row));
            previous = row;
        }
        int total = rowBytes * height;
        return "^GFA," + total + "," + total + "," + rowBytes + "," + data;
    }

    // Quarter turns clockwise.
    static LabelImage turn(LabelImage image, int degrees) {
        LabelImage turned = image;
        for (int n = 0; n < degrees / 90; n++) {
            byte[] source = turned.rows();
            int width = turned.height();
            int height = turned.width();
            int rowBytes = (width + 7) / 8;
            byte[] out = new byte[rowBytes * height];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int sx = y;
                    int sy = turned.height() - 1 - x;
                    if ((source[sy * turned.rowBytes() + sx / 8] >> (7 - sx % 8) & 1) == 1) {
                        out[y * rowBytes + x / 8] |= (byte) (0x80 >> x % 8);
                    }
                }
            }
            turned = new LabelImage(turned.id(), turned.name(), width, height, Base64.getEncoder().encodeToString(out));
        }
        return turned;
    }

    static byte[] scale(LabelImage image, int width, int height) {
        byte[] source = image.rows();
        int sourceRow = image.rowBytes();
        int rowBytes = (width + 7) / 8;
        byte[] out = new byte[rowBytes * height];
        for (int y = 0; y < height; y++) {
            int y0 = y * image.height() / height;
            int y1 = Math.max(y0 + 1, (y + 1) * image.height() / height);
            for (int x = 0; x < width; x++) {
                int x0 = x * image.width() / width;
                int x1 = Math.max(x0 + 1, (x + 1) * image.width() / width);
                int black = 0;
                for (int sy = y0; sy < y1; sy++) {
                    for (int sx = x0; sx < x1; sx++) {
                        black += source[sy * sourceRow + sx / 8] >> (7 - sx % 8) & 1;
                    }
                }
                if (black >= (y1 - y0) * (x1 - x0) * BLACK_SHARE) {
                    out[y * rowBytes + x / 8] |= (byte) (0x80 >> x % 8);
                }
            }
        }
        return out;
    }

    // ZPL run lengths: G to Y repeat the next digit 1 to 19 times, g to z repeat it 20 to 400 times in steps of 20.
    // A comma fills the rest of the row with 0 and an exclamation mark fills it with F.
    static String compress(String row) {
        int end = row.length();
        char last = row.charAt(end - 1);
        String fill = "";
        if (last == '0' || last == 'F') {
            while (end > 0 && row.charAt(end - 1) == last) {
                end--;
            }
            fill = last == '0' ? "," : "!";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < end; ) {
            int run = 1;
            while (i + run < end && row.charAt(i + run) == row.charAt(i)) {
                run++;
            }
            i += run;
            char digit = row.charAt(i - 1);
            for (; run > 400; run -= 400) {
                out.append('z').append(digit);
            }
            if (run < 3) {
                out.append(String.valueOf(digit).repeat(run));
                continue;
            }
            if (run >= 20) {
                out.append((char) ('g' + run / 20 - 1));
            }
            if (run % 20 > 0) {
                out.append((char) ('G' + run % 20 - 1));
            }
            out.append(digit);
        }
        return out.append(fill).toString();
    }

    public static String bmpDataUri(LabelImage image) {
        byte[] source = image.rows();
        int sourceRow = image.rowBytes();
        int rowBytes = (sourceRow + 3) / 4 * 4;
        byte[] bmp = new byte[62 + rowBytes * image.height()];
        bmp[0] = 'B';
        bmp[1] = 'M';
        int32(bmp, 2, bmp.length);
        int32(bmp, 10, 62);
        int32(bmp, 14, 40);
        int32(bmp, 18, image.width());
        int32(bmp, 22, image.height());
        bmp[26] = 1;
        bmp[28] = 1;
        int32(bmp, 34, rowBytes * image.height());
        int32(bmp, 46, 2);
        bmp[54] = bmp[55] = bmp[56] = (byte) 0xFF;
        for (int y = 0; y < image.height(); y++) {
            System.arraycopy(source, y * sourceRow, bmp, 62 + (image.height() - 1 - y) * rowBytes, sourceRow);
        }
        return "data:image/bmp;base64," + Base64.getEncoder().encodeToString(bmp);
    }

    private static void int32(byte[] out, int at, int value) {
        for (int i = 0; i < 4; i++) {
            out[at + i] = (byte) (value >> 8 * i);
        }
    }

    private static String hex(byte[] bytes, int from, int length) {
        StringBuilder out = new StringBuilder(length * 2);
        for (int i = from; i < from + length; i++) {
            out.append(Character.toUpperCase(Character.forDigit(bytes[i] >> 4 & 15, 16)))
                    .append(Character.toUpperCase(Character.forDigit(bytes[i] & 15, 16)));
        }
        return out.toString();
    }
}
