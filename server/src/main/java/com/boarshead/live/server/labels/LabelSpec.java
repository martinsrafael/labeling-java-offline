package com.boarshead.live.server.labels;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LabelSpec {

    public static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    public static final Map<String, List<String>> FIELDS = Map.of(
            "box", List.of("Product name", "Prod ID", "Prod #", "Net weight", "Net wt. lbs", "Weight", "Pack date", "Use by", "Use by date", "Sell by",
                    "Sell by date", "Lot", "Box serial", "GTIN", "Establishment", "Distributed by", "Barcode", "2D barcode"),
            "pallet", List.of("SSCC", "Product name", "Prod ID", "Prod #", "Boxes", "Net weight", "Net wt. lbs", "Weight", "Gross weight", "Pack date",
                    "Use by", "Use by date", "Sell by", "Sell by date", "Lot", "GTIN", "Establishment", "Distributed by", "Barcode",
                    "2D barcode"));
    public static final double MIN_INCHES = 1;
    public static final double MAX_INCHES = 12;
    private static final Pattern SIZE = Pattern.compile("^(\\d{1,2}(?:\\.\\d{1,2})?) × (\\d{1,2}(?:\\.\\d{1,2})?) in$");
    public static final Map<String, Double> TEXT_SIZE_CQW = Map.of("S", 3.4, "M", 4.4, "L", 6.2, "XL", 8.5);
    public static final int MIN_POINTS = 4;
    public static final int MAX_POINTS = 144;
    private static final Pattern POINTS = Pattern.compile("^[0-9]{1,3}$");
    private static final Pattern COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Pattern CUSTOM_ID = Pattern.compile("^CF[0-9]{1,6}$");
    private static final Pattern IMAGE_ID = Pattern.compile("^IM[0-9]{1,6}$");
    private static final int MAX_IMAGES = 4;
    private static final int MAX_IMAGE_SIDE = 600;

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

    public static boolean textSize(String size) {
        if (size == null || TEXT_SIZE_CQW.containsKey(size)) {
            return size != null;
        }
        return POINTS.matcher(size).matches() && Integer.parseInt(size) >= MIN_POINTS
                && Integer.parseInt(size) <= MAX_POINTS;
    }

    public static String kind(String field) {
        return switch (field) {
            case "Barcode" -> "bar";
            case "2D barcode" -> "dm";
            default -> field.startsWith("image:") ? "img" : "text";
        };
    }

    // A draft is an unsaved label shown in preview, so it may have no id or name yet.
    public static void validate(Label label, boolean draft) {
        if (!draft && (label.id() == null || !ID.matcher(label.id()).matches())) {
            throw new IllegalArgumentException("invalid label id: " + label.id());
        }
        if (!draft && (label.name() == null || label.name().isBlank())) {
            throw new IllegalArgumentException("Enter a name for the label.");
        }
        if (label.name() != null && label.name().length() > 60) {
            throw new IllegalArgumentException("name must be at most 60 characters");
        }
        if (label.type() == null || !FIELDS.containsKey(label.type())) {
            throw new IllegalArgumentException("type must be box or pallet: " + label.type());
        }
        if (inches(label.size()) == null) {
            throw new IllegalArgumentException("unknown label size: " + label.size());
        }
        if (!"horizontal".equals(label.direction()) && !"vertical".equals(label.direction())) {
            throw new IllegalArgumentException("direction must be horizontal or vertical: " + label.direction());
        }
        Set<String> customFields = new HashSet<>();
        for (CustomField c : label.customFields()) {
            validate(c);
            if (!customFields.add(c.field())) {
                throw new IllegalArgumentException("duplicate custom field id: " + c.id());
            }
        }
        if (label.images().size() > MAX_IMAGES) {
            throw new IllegalArgumentException("A label can have at most " + MAX_IMAGES + " images.");
        }
        Set<String> images = new HashSet<>();
        for (LabelImage image : label.images()) {
            validate(image);
            if (!images.add(image.field())) {
                throw new IllegalArgumentException("duplicate image id: " + image.id());
            }
        }
        Set<String> placed = new HashSet<>();
        for (LabelItem item : label.layout()) {
            if (item == null || item.field() == null) {
                throw new IllegalArgumentException("layout item must have a field");
            }
            if (!FIELDS.get(label.type()).contains(item.field()) && !customFields.contains(item.field())
                    && !images.contains(item.field())) {
                throw new IllegalArgumentException("unknown field for a " + label.type() + " label: " + item.field());
            }
            if (!placed.add(item.field())) {
                throw new IllegalArgumentException("field is on the label twice: " + item.field());
            }
            validate(item);
        }
        if (!draft && label.layout().isEmpty()) {
            throw new IllegalArgumentException("Add at least one item to the label.");
        }
        if (!draft && !label.products().all() && label.products().codes().isEmpty()) {
            throw new IllegalArgumentException("Select at least one product, or choose All products.");
        }
        if (!draft && !label.plants().all() && label.plants().codes().isEmpty()) {
            throw new IllegalArgumentException("Select at least one UP, or choose All UPs.");
        }
    }

    private static void validate(LabelItem item) {
        String kind = kind(item.field());
        range("x", item.x(), 0, 100);
        range("y", item.y(), 0, 100);
        if (item.turn() != 0 && item.turn() != 90 && item.turn() != 180 && item.turn() != 270) {
            throw new IllegalArgumentException("rotation must be 0, 90, 180 or 270: " + item.rotation());
        }
        // A quarter turn swaps the sides, and how far they reach depends on the label size.
        boolean upright = item.turn() % 180 == 0;
        if (!textSize(item.size())) {
            throw new IllegalArgumentException("text size must be S, M, L, XL or " + MIN_POINTS + " to " + MAX_POINTS
                    + " points: " + item.size());
        }
        if (item.bg() != null && !item.bg().isEmpty() && !COLOR.matcher(item.bg()).matches()) {
            throw new IllegalArgumentException("background must be a #rrggbb colour: " + item.bg());
        }
        if (!"text".equals(kind)) {
            if (item.w() == null) {
                throw new IllegalArgumentException(item.field() + " needs a width");
            }
            range("width", item.w(), 10, 100);
            if (upright && item.x() + item.w() > 100) {
                throw new IllegalArgumentException(item.field() + " runs past the right edge: left " + item.x()
                        + "% + width " + item.w() + "% is over 100%");
            }
        }
        if ("bar".equals(kind)) {
            if (item.h() == null) {
                throw new IllegalArgumentException(item.field() + " needs a height");
            }
            range("height", item.h(), 5, 60);
            if (upright && item.y() + item.h() > 100) {
                throw new IllegalArgumentException(item.field() + " runs past the bottom edge: top " + item.y()
                        + "% + height " + item.h() + "% is over 100%");
            }
        }
    }

    private static void validate(LabelImage image) {
        if (image == null || image.id() == null || !IMAGE_ID.matcher(image.id()).matches()) {
            throw new IllegalArgumentException("image id must look like IM1: " + (image == null ? null : image.id()));
        }
        if (image.name() == null || image.name().isBlank() || image.name().length() > 30) {
            throw new IllegalArgumentException("image name must be 1 to 30 characters");
        }
        range("image width", image.width(), 8, MAX_IMAGE_SIDE);
        range("image height", image.height(), 8, MAX_IMAGE_SIDE);
        int expected = image.rowBytes() * image.height();
        try {
            if (image.bits() == null || image.rows().length != expected) {
                throw new IllegalArgumentException("image " + image.name() + " does not match its size");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("image " + image.name() + " is not a valid picture");
        }
    }

    private static void validate(CustomField c) {
        if (c == null || c.id() == null || !CUSTOM_ID.matcher(c.id()).matches()) {
            throw new IllegalArgumentException("custom field id must look like CF1: " + (c == null ? null : c.id()));
        }
        if (c.name() == null || c.name().isBlank() || c.name().length() > 30) {
            throw new IllegalArgumentException("custom field name must be 1 to 30 characters");
        }
        range("custom field max length", c.maxLength(), 1, 40);
        if (c.defaultValue() != null && c.defaultValue().length() > c.maxLength()) {
            throw new IllegalArgumentException("default value of " + c.name() + " is longer than its max length");
        }
    }

    private static void range(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be " + min + " to " + max + ": " + value);
        }
    }
}
