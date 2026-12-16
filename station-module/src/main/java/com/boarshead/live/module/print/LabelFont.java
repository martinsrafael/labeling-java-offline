package com.boarshead.live.module.print;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;

// The admin designer draws text with these same font files, so widths and baselines match the print.
public final class LabelFont {

    public static final LabelFont REGULAR = load("RobotoCondensed-Regular.ttf", "LBLCOND");
    public static final LabelFont BOLD = load("RobotoCondensed-Bold.ttf", "LBLCONDB");

    // shortcut: assumes the Zebra scales ^A@ height to the font's em, like CSS font-size; adjust after a test print if not.
    static final double HEIGHT_PER_EM = 1.0;

    private final String printerName;
    private final byte[] file;
    private final int unitsPerEm;
    private final int ascender;
    private final int descender;
    private final int[] advance = new int[256];

    private LabelFont(String printerName, byte[] file) {
        this.printerName = printerName;
        this.file = file;
        ByteBuffer b = ByteBuffer.wrap(file);
        int head = table(b, "head");
        int hhea = table(b, "hhea");
        unitsPerEm = b.getShort(head + 18) & 0xFFFF;
        ascender = b.getShort(hhea + 4);
        descender = -b.getShort(hhea + 6);
        int metrics = b.getShort(hhea + 34) & 0xFFFF;
        int hmtx = table(b, "hmtx");
        int[] glyphs = latinGlyphs(b, table(b, "cmap"));
        for (int ch = 0; ch < 256; ch++) {
            int g = Math.min(glyphs[ch], metrics - 1);
            advance[ch] = b.getShort(hmtx + 4 * g) & 0xFFFF;
        }
    }

    public static List<LabelFont> all() {
        return List.of(REGULAR, BOLD);
    }

    public String file() {
        return "E:" + printerName + ".TTF";
    }

    // ~DY stores the font in the printer's flash, so it survives power cycles; ASCII hex is safe with XON/XOFF.
    public String download() {
        return "~DYE:" + printerName + ",A,T," + file.length + ",," + HexFormat.of().withUpperCase().formatHex(file);
    }

    public int width(String text, int size) {
        long units = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            units += advance[c < 256 ? c : '?'];
        }
        return (int) Math.round(units * (double) size / unitsPerEm);
    }

    // The longest start of the text that fits, cut at whole characters as the printer would show it.
    public String fit(String text, int size, int room) {
        int end = text.length();
        while (end > 0 && width(text.substring(0, end), size) > room) {
            end--;
        }
        return text.substring(0, end);
    }

    // Where the baseline sits below the top of a line box one em tall (CSS line-height: 1).
    public int baseline(int size) {
        double halfLeading = (unitsPerEm - ascender - descender) / 2.0;
        return (int) Math.round((halfLeading + ascender) * size / unitsPerEm);
    }

    static int printerHeight(int size) {
        return (int) Math.round(size * HEIGHT_PER_EM);
    }

    private static LabelFont load(String resource, String printerName) {
        try (InputStream in = LabelFont.class.getResourceAsStream("/module/fonts/" + resource)) {
            if (in == null) {
                throw new IllegalStateException("missing font " + resource);
            }
            return new LabelFont(printerName, in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int table(ByteBuffer b, String tag) {
        int count = b.getShort(4) & 0xFFFF;
        for (int i = 0; i < count; i++) {
            int entry = 12 + 16 * i;
            byte[] name = {b.get(entry), b.get(entry + 1), b.get(entry + 2), b.get(entry + 3)};
            if (new String(name, StandardCharsets.ISO_8859_1).equals(tag)) {
                return b.getInt(entry + 8);
            }
        }
        throw new IllegalStateException("font has no " + tag + " table");
    }

    // Glyph numbers for codes 0-255 from the Windows Unicode cmap (format 4).
    private static int[] latinGlyphs(ByteBuffer b, int cmap) {
        int subtables = b.getShort(cmap + 2) & 0xFFFF;
        for (int i = 0; i < subtables; i++) {
            int platform = b.getShort(cmap + 4 + 8 * i) & 0xFFFF;
            int s = cmap + b.getInt(cmap + 8 + 8 * i);
            if (platform != 3 || (b.getShort(s) & 0xFFFF) != 4) {
                continue;
            }
            int segments = (b.getShort(s + 6) & 0xFFFF) / 2;
            int ends = s + 14;
            int starts = ends + 2 * segments + 2;
            int deltas = starts + 2 * segments;
            int offsets = deltas + 2 * segments;
            int[] glyphs = new int[256];
            for (int ch = 0; ch < 256; ch++) {
                for (int k = 0; k < segments; k++) {
                    if (ch > (b.getShort(ends + 2 * k) & 0xFFFF)) {
                        continue;
                    }
                    int start = b.getShort(starts + 2 * k) & 0xFFFF;
                    if (ch >= start) {
                        int delta = b.getShort(deltas + 2 * k);
                        int offset = b.getShort(offsets + 2 * k) & 0xFFFF;
                        if (offset == 0) {
                            glyphs[ch] = (ch + delta) & 0xFFFF;
                        } else {
                            int g = b.getShort(offsets + 2 * k + offset + 2 * (ch - start)) & 0xFFFF;
                            glyphs[ch] = g == 0 ? 0 : (g + delta) & 0xFFFF;
                        }
                    }
                    break;
                }
            }
            return glyphs;
        }
        throw new IllegalStateException("font has no Unicode cmap");
    }
}
