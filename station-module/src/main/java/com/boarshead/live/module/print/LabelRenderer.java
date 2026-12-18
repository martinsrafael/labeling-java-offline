package com.boarshead.live.module.print;

import java.util.Map;

public final class LabelRenderer {

    // The admin canvas draws bars in the top 82% of a barcode item and its text line at 2.6cqw.
    static final double BAR_SHARE = 0.82;
    static final double BAR_TEXT_CQW = 2.6;
    // Square ECC 200 sizes: modules per side and the data codewords each holds.
    private static final int[][] DATA_MATRIX_SIZES = {{10, 3}, {12, 5}, {14, 8}, {16, 12}, {18, 18}, {20, 22},
            {22, 30}, {24, 36}, {26, 44}, {32, 62}, {36, 86}, {40, 114}, {44, 144}, {48, 174}, {52, 204}};

    private LabelRenderer() {
    }

    public static String render(Label label, Map<String, String> values) {
        return render(label, values, LabelSpec.DEFAULT_DPI, LabelFont.TEXT.file());
    }

    // font is a TrueType file on the printer, or "0" for Zebra's built-in font 0.
    public static String render(Label label, Map<String, String> values, int dpi, String font) {
        int width = LabelSpec.widthDots(label.size(), dpi);
        int height = LabelSpec.heightDots(label.size(), dpi);
        Canvas canvas = label.vertical() ? new Canvas(height, width, true, dpi, font)
                : new Canvas(width, height, false, dpi, font);
        StringBuilder zpl = new StringBuilder("^XA^CI27^PW").append(width).append("^LL").append(height);
        for (LabelItem item : label.layout()) {
            Placed p = new Placed(item, canvas);
            zpl.append(switch (LabelSpec.kind(item.field())) {
                case "bar" -> barcode(p, values.getOrDefault("Barcode", ""));
                case "dm" -> dataMatrix(p, values.getOrDefault("2D barcode", ""));
                case "img" -> image(p, label);
                default -> text(p, values.getOrDefault(item.field(), ""));
            });
        }
        return zpl.append("^XZ").toString();
    }

    // The design as drawn on screen. A vertical label is drawn lying down and printed a quarter turn clockwise.
    private record Canvas(int width, int height, boolean vertical, int dpi, String font) {

        // ^FT puts the start of the text's baseline at the point, so text lands where the designer draws it.
        String baseline(int x, int y) {
            return vertical ? "^FT" + Math.max(0, height - y) + "," + x : "^FT" + x + "," + y;
        }

        String origin(int x, int y, int w, int h) {
            return vertical ? "^FO" + Math.max(0, height - y - h) + "," + x : "^FO" + x + "," + y;
        }

        char letter(int turn) {
            return "NRIB".charAt((turn + (vertical ? 90 : 0)) % 360 / 90);
        }

        int turn(int turn) {
            return (turn + (vertical ? 90 : 0)) % 360;
        }

        String box(int x, int y, int w, int h) {
            return origin(x, y, w, h) + "^FR^GB" + (vertical ? h : w) + "," + (vertical ? w : h) + "," + Math.min(w, h)
                    + ",B,0^FS";
        }
    }

    private record Placed(LabelItem item, Canvas canvas, int x, int y, int turn) {
        Placed(LabelItem item, Canvas canvas) {
            this(item, canvas, percent(item.x(), canvas.width()), percent(item.y(), canvas.height()), item.turn());
        }

        int labelWidth() {
            return canvas.width();
        }

        int labelHeight() {
            return canvas.height();
        }

        boolean upright() {
            return turn % 180 == 0;
        }

        // Where a part of the item lands once the item, bw by bh before turning, is turned about its top left corner.
        int[] part(int px, int py, int pw, int ph, int bw, int bh) {
            return switch (turn) {
                case 90 -> new int[] {x + bh - py - ph, y + px, ph, pw};
                case 180 -> new int[] {x + bw - px - pw, y + bh - py - ph, pw, ph};
                case 270 -> new int[] {x + py, y + bw - px - pw, ph, pw};
                default -> new int[] {x + px, y + py, pw, ph};
            };
        }
    }

    private static String text(Placed p, String value) {
        int size = LabelSpec.fontDots(p.item().size(), p.labelWidth(), p.canvas().dpi());
        LabelFont font = LabelFont.TEXT;
        int extra = p.item().bold() ? LabelFont.BOLD_DOTS : 0;
        int room = p.upright() ? p.labelWidth() - p.x() : p.labelHeight() - p.y();
        String shown = font.fit(value, size, room - extra);
        if (shown.isEmpty()) {
            return "";
        }
        int length = font.width(shown, size) + extra;
        int base = font.baseline(size);
        // The designer turns a text box about its top left corner, then slides it back to Left and Top.
        int[] pen = switch (p.turn()) {
            case 90 -> new int[] {p.x() + size - base, p.y()};
            case 180 -> new int[] {p.x() + length, p.y() + size - base};
            case 270 -> new int[] {p.x() + base, p.y() + length};
            default -> new int[] {p.x(), p.y() + base};
        };
        String zpl = textField(p.canvas(), pen[0], pen[1], p.turn(), size, font, shown);
        if (extra > 0) {
            int[] along = switch (p.turn()) {
                case 90 -> new int[] {0, extra};
                case 180 -> new int[] {-extra, 0};
                case 270 -> new int[] {0, -extra};
                default -> new int[] {extra, 0};
            };
            zpl += textField(p.canvas(), pen[0] + along[0], pen[1] + along[1], p.turn(), size, font, shown);
        }
        // Drawn last with ^FR so it inverts the text inside it.
        return LabelSpec.dark(p.item().bg()) ? zpl + darkBackground(p, p.x(), p.y(), size, length) : zpl;
    }

    private static String textField(Canvas canvas, int x, int y, int turn, int size, LabelFont font, String value) {
        int height = LabelFont.printerHeight(size);
        String select = "0".equals(canvas.font())
                ? "^A0" + canvas.letter(turn) + "," + height + "," + height
                : "^A@" + canvas.letter(turn) + "," + height + "," + height + "," + canvas.font();
        return canvas.baseline(x, y) + select + "^FD" + Zpl.escapeZplData(value) + "^FS";
    }

    // Padding matches the canvas item's 0.1em 0.2em, so the black box is about the size drawn on screen.
    private static String darkBackground(Placed p, int x, int y, int font, int textWidth) {
        int padX = Math.round(font * (p.upright() ? 0.2f : 0.1f));
        int padY = Math.round(font * (p.upright() ? 0.1f : 0.2f));
        int left = Math.max(0, x - padX);
        int top = Math.max(0, y - padY);
        int width = Math.min(x + (p.upright() ? textWidth : font) + padX, p.labelWidth()) - left;
        int height = Math.min(y + (p.upright() ? font : textWidth) + padY, p.labelHeight()) - top;
        return p.canvas().box(left, top, width, height);
    }

    private static String barcode(Placed p, String data) {
        if (data.isEmpty()) {
            return "";
        }
        int boxWidth = percent(p.item().w(), p.labelWidth());
        int boxHeight = percent(p.item().h(), p.labelHeight());
        int font = (int) Math.round(BAR_TEXT_CQW / 100 * p.labelWidth());
        int below = p.upright() ? p.labelHeight() - p.y() : p.labelWidth() - p.x();
        int barHeight = Math.max(1, Math.min((int) Math.round(boxHeight * BAR_SHARE), below - font));
        int modules = barcodeModules(data);
        int module = 1;
        for (int m = 4; m >= 1; m--) {
            if (modules * m <= boxWidth) {
                module = m;
                break;
            }
        }
        int[] bars = p.part(Math.max(0, (boxWidth - modules * module) / 2), 0, modules * module, barHeight, boxWidth,
                barHeight + font);
        String line = LabelFont.TEXT.fit(data, font, boxWidth);
        int start = (boxWidth - LabelFont.TEXT.width(line, font)) / 2;
        int[] pen = p.part(start, barHeight + LabelFont.TEXT.baseline(font), 0, 0, boxWidth, barHeight + font);
        char letter = p.canvas().letter(p.turn());
        return p.canvas().origin(bars[0], bars[1], bars[2], bars[3]) + "^BY" + module + ",3," + barHeight + "^BC" + letter
                + "," + barHeight + ",N,N,N,D^FD" + Zpl.escapeZplData(data) + "^FS"
                + textField(p.canvas(), pen[0], pen[1], p.turn(), font, LabelFont.TEXT, line);
    }

    private static String dataMatrix(Placed p, String data) {
        if (data.isEmpty()) {
            return "";
        }
        int side = Math.min(percent(p.item().w(), p.labelWidth()),
                Math.min(p.labelWidth() - p.x(), p.labelHeight() - p.y()));
        int modules = dataMatrixModules(data);
        if (side < modules) {
            return "";
        }
        int element = Math.min(side / modules, 20);
        return p.canvas().origin(p.x(), p.y(), modules * element, modules * element) + "^BX"
                + p.canvas().letter(p.turn()) + "," + element + ",200,,,,_^FD" + Zpl.escapeZplData(data) + "^FS";
    }

    private static String image(Placed p, Label label) {
        LabelImage image = label.images().stream().filter(i -> i.field().equals(p.item().field())).findFirst()
                .orElse(null);
        if (image == null) {
            return "";
        }
        double tall = p.upright() ? (double) image.height() / image.width() : (double) image.width() / image.height();
        int span = percent(p.item().w(), p.labelWidth());
        int width = Math.min(p.upright() ? span : (int) Math.round(span / tall), p.labelWidth() - p.x());
        int height = (int) Math.round(width * tall);
        if (height > p.labelHeight() - p.y()) {
            height = p.labelHeight() - p.y();
            width = (int) Math.round(height / tall);
        }
        if (width < 8 || height < 8) {
            return "";
        }
        boolean vertical = p.canvas().vertical();
        return p.canvas().origin(p.x(), p.y(), width, height)
                + LabelGraphic.zpl(LabelGraphic.turn(image, p.canvas().turn(p.turn())), vertical ? height : width,
                        vertical ? width : height)
                + "^FS";
    }

    static int barcodeModules(String data) {
        String symbols = data.replaceAll("[()]", "");
        int digits = (int) symbols.chars().filter(Character::isDigit).count();
        return ((digits + 1) / 2 + symbols.length() - digits + 3) * 11 + 13;
    }

    // The printer picks the symbol size; this estimate only sets how big each square can be.
    static int dataMatrixModules(String data) {
        int codewords = 0;
        for (int i = 0; i < data.length(); codewords++) {
            boolean pair = i + 1 < data.length()
                    && (data.charAt(i) == '_' || Character.isDigit(data.charAt(i)) && Character.isDigit(data.charAt(i + 1)));
            i += pair ? 2 : 1;
        }
        for (int[] size : DATA_MATRIX_SIZES) {
            if (size[1] >= codewords) {
                return size[0];
            }
        }
        return DATA_MATRIX_SIZES[DATA_MATRIX_SIZES.length - 1][0];
    }

    private static int percent(int percent, int dots) {
        return (int) Math.round(percent / 100.0 * dots);
    }
}
