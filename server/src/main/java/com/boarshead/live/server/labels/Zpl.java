package com.boarshead.live.server.labels;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Pure ZPL builders for GS1 data and escaping. */
public final class Zpl {

    public record Gs1Fields(String gtin, String weight, String expDate, String dateAi, String serial, String lot) {
    }

    public record Segment(String ai, String value) {
    }

    // GS1 General Specifications: AIs with these first two digits have a predefined length and need no FNC1 after them.
    private static final Set<String> FIXED_LENGTH_AI = Set.of("00", "01", "02", "03", "04", "11", "12", "13", "14",
            "15", "16", "17", "18", "19", "20", "31", "32", "33", "34", "35", "36", "41");

    private Zpl() {
    }

    // For ^BC mode D: the printer reads the (AI) markers, adds FNC1 and switches Code 128 subsets itself.
    public static String buildGs1128BarcodeData(List<Segment> segments) {
        return segments.stream()
                .filter(s -> !s.value().isEmpty())
                .map(s -> "(" + s.ai() + ")" + sanitizeCode128(s.value()))
                .collect(Collectors.joining());
    }

    // For ^BX with _ as escape character: _1 is FNC1, first to mark GS1 data and then to end a variable-length AI.
    public static String buildGs1DataMatrixData(List<Segment> segments) {
        List<Segment> filled = segments.stream().filter(s -> !s.value().isEmpty()).toList();
        StringBuilder data = new StringBuilder();
        for (int i = 0; i < filled.size(); i++) {
            Segment s = filled.get(i);
            data.append(s.ai()).append(sanitizeCode128(s.value()).replace("_", "__"));
            if (i < filled.size() - 1 && !FIXED_LENGTH_AI.contains(s.ai().substring(0, 2))) {
                data.append("_1");
            }
        }
        return data.isEmpty() ? "" : "_1" + data;
    }

    // > is a Code 128 invocation character and ( ) mark AIs in mode D.
    private static String sanitizeCode128(String value) {
        return escapeZplData(value).replaceAll("[>()]", "");
    }

    // ^ and ~ are ZPL command prefixes and corrupt ^FD data if left in.
    public static String escapeZplData(String value) {
        return value == null ? "" : value.replaceAll("[\\^~]", "");
    }

    // Mirrors labeling-interface/src/utils/printRequest.js's buildGs1Barcode.
    public static List<Segment> gs1Segments(Gs1Fields f) {
        String dateAi = f.dateAi() == null ? "" : f.dateAi();
        String dateAiCode = "SELLBY".equals(dateAi.toUpperCase(Locale.ROOT)) || "15".equals(dateAi) ? "15" : "17";
        return Stream.of(
                        segment("01", f.gtin(), 14),
                        segment("3202", f.weight(), 6),
                        segment(dateAiCode, f.expDate(), 6),
                        segment("21", f.serial(), 8),
                        segment("10", f.lot(), 20))
                .filter(s -> !s.value().isEmpty())
                .toList();
    }

    public static Segment segment(String ai, String value, int maxLength) {
        String trimmed = value == null ? "" : value.strip();
        return new Segment(ai, trimmed.substring(0, Math.min(trimmed.length(), maxLength)));
    }
}
