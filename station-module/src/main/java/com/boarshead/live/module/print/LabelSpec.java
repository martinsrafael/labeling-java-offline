package com.boarshead.live.module.print;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LabelSpec {

    public static final int DEFAULT_DPI = 300;
    public static final double MIN_INCHES = 1;
    public static final double MAX_INCHES = 12;
    private static final Pattern SIZE = Pattern.compile("^(\\d{1,2}(?:\\.\\d{1,2})?) × (\\d{1,2}(?:\\.\\d{1,2})?) in$");
    public static final Map<String, Double> TEXT_SIZE_CQW = Map.of("S", 3.4, "M", 4.4, "L", 6.2, "XL", 8.5);
    public static final int MIN_POINTS = 4;
    public static final int MAX_POINTS = 144;
    private static final Pattern POINTS = Pattern.compile("^[0-9]{1,3}$");

    private LabelSpec() {
    }

    // The size text carries its own measures, width first, so a size added on the server needs no new release.
    public static double[] inches(String size) {
        Matcher m = size == null ? null : SIZE.matcher(size);
        if (m == null || !m.matches()) {
            return null;
        }
        double[] inches = {Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))};
        for (double side : inches) {
            if (side < MIN_INCHES || side > MAX_INCHES) {
                return null;
            }
        }
        return inches;
    }

    static int widthDots(String size, int dpi) {
        return (int) Math.round(inches(size)[0] * dpi);
    }

    static int heightDots(String size, int dpi) {
        return (int) Math.round(inches(size)[1] * dpi);
    }

    public static boolean textSize(String size) {
        if (size == null || TEXT_SIZE_CQW.containsKey(size)) {
            return size != null;
        }
        return POINTS.matcher(size).matches() && Integer.parseInt(size) >= MIN_POINTS
                && Integer.parseInt(size) <= MAX_POINTS;
    }

    // A named size follows the label width; a number is a point size, 72 to the inch.
    public static int fontDots(String size, int labelWidth, int dpi) {
        Double cqw = TEXT_SIZE_CQW.get(size);
        return (int) Math.round(cqw != null ? cqw / 100 * labelWidth : Integer.parseInt(size) / 72.0 * dpi);
    }

    public static String kind(String field) {
        return switch (field) {
            case "Barcode" -> "bar";
            case "2D barcode" -> "dm";
            default -> field.startsWith("image:") ? "img" : "text";
        };
    }

    // Same rule as the admin page's textColor(): a background darker than this gets white text.
    public static boolean dark(String bg) {
        if (bg == null || bg.isEmpty()) {
            return false;
        }
        int n = Integer.parseInt(bg.substring(1), 16);
        double lum = 0.299 * (n >> 16) + 0.587 * (n >> 8 & 255) + 0.114 * (n & 255);
        return lum < 140;
    }
}
