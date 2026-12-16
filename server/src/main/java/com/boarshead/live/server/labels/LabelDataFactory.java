package com.boarshead.live.server.labels;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class LabelDataFactory {

    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.US);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("MM/dd/yy", Locale.US);
    private static final DateTimeFormatter YYMMDD = DateTimeFormatter.ofPattern("yyMMdd");

    public record Inputs(String netWeightLb, String lot, String serial, Map<String, String> custom) {
    }

    private LabelDataFactory() {
    }

    public static LabelData build(Label label, Product p, Plant up, Inputs in, LocalDate today) {
        List<String> warnings = new ArrayList<>();
        if (!label.products().includes(p.epn())) {
            warnings.add("Product " + p.epn() + " is not linked to this label.");
        }
        if (!label.plants().includes(up.code())) {
            warnings.add(up.name() + " is not linked to this label.");
        }
        BigDecimal net = netWeight(in.netWeightLb(), p, warnings);
        boolean pallet = label.pallet();
        int boxes = p.casePerPallet() == null ? 0 : p.casePerPallet();
        BigDecimal count = BigDecimal.valueOf(boxes);
        BigDecimal tare = p.boxTare() == null ? BigDecimal.ZERO : p.boxTare();
        LocalDate useBy = today.plusDays(p.shelfLifeDays());
        String lot = isBlank(in.lot()) ? today.format(YYMMDD) + "01" : in.lot().strip();
        if (lot.length() > 20) {
            throw new IllegalArgumentException("lot must be at most 20 characters");
        }
        String serial = padSerial(in.serial() == null ? "" : in.serial().strip());
        String gtin = orEmpty(p.gtin()).strip();
        String sscc = sscc(up.code());

        Map<String, String> values = new LinkedHashMap<>();
        values.put("SSCC", sscc);
        values.put("Product name", orEmpty(p.description()));
        values.put("Prod ID", "PROD ID");
        values.put("Prod #", orEmpty(p.epn()));
        values.put("Boxes", "BOXES " + boxes);
        values.put("Net weight", pallet ? "NET " + two(net.multiply(count)) + " LB" : "NET WT " + two(net) + " LB");
        values.put("Net wt. lbs", "NET WT. LBS");
        values.put("Weight", two(pallet ? net.multiply(count) : net));
        values.put("Gross weight", "GROSS " + two(net.add(tare).multiply(count)) + " LB");
        values.put("Pack date", "PACKED " + today.format(LONG_DATE).toUpperCase(Locale.US));
        values.put("Use by", "USE BY");
        values.put("Use by date", useBy.format(SHORT_DATE));
        values.put("Sell by", "SELL BY");
        values.put("Sell by date", useBy.format(SHORT_DATE));
        values.put("Lot", "LOT " + lot);
        values.put("Box serial", serial.isEmpty() ? "" : "S/N " + lot + "-" + serial);
        values.put("GTIN", gtin.isEmpty() ? "" : "GTIN " + gtin);
        values.put("Establishment", orEmpty(up.establishment()));
        values.put("Distributed by", "Distributed By: Frank Brunckhorst Co., NY,NY 11206-3886");
        List<Zpl.Segment> gs1 = pallet
                ? List.of(Zpl.segment("00", sscc, 18), Zpl.segment("02", gtin, 14), Zpl.segment("37", String.valueOf(boxes), 8))
                : Zpl.gs1Segments(new Zpl.Gs1Fields(gtin,
                String.format("%06d", net.movePointRight(2).intValueExact()), "", "17", "", lot));
        values.put("Barcode", Zpl.buildGs1128BarcodeData(gs1));
        values.put("2D barcode", Zpl.buildGs1DataMatrixData(gs1));
        for (CustomField c : label.customFields()) {
            values.put(c.field(), customValue(c, in.custom(), warnings));
        }
        return new LabelData(values, List.copyOf(warnings));
    }

    private static String customValue(CustomField c, Map<String, String> custom, List<String> warnings) {
        String typed = custom == null ? null : custom.get(c.id());
        String value = isBlank(typed) ? orEmpty(c.defaultValue()).strip() : typed.strip();
        if (value.length() > c.maxLength()) {
            throw new IllegalArgumentException(c.name() + " must be at most " + c.maxLength() + " characters");
        }
        if (value.isEmpty()) {
            warnings.add(c.name() + " has no value.");
        }
        return (c.printsName() ? c.name().toUpperCase(Locale.US) + " " : "") + value;
    }

    // The admin SSCC is 17 digits; (00) needs 18, so the GS1 check digit is appended.
    public static String sscc(String upCode) {
        int first = upCode == null || upCode.isEmpty() ? 0 : upCode.toUpperCase(Locale.ROOT).charAt(0) % 100;
        String body = "00042360" + String.format("%02d", first) + "1000400";
        return body + checkDigit(body);
    }

    public static int checkDigit(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int weight = (digits.length() - i) % 2 == 1 ? 3 : 1;
            sum += (digits.charAt(i) - '0') * weight;
        }
        return (10 - sum % 10) % 10;
    }

    private static BigDecimal netWeight(String raw, Product p, List<String> warnings) {
        if (isBlank(raw)) {
            if (p.target() == null || p.target().signum() <= 0) {
                throw new IllegalArgumentException("net weight is required: product " + p.epn() + " has no target");
            }
            BigDecimal target = p.target().setScale(2, RoundingMode.HALF_UP);
            warnings.add("No weight entered: using the product target, " + target.toPlainString() + " lb.");
            return checkMaximum(target);
        }
        String message = "net weight must be a positive number";
        BigDecimal weight;
        try {
            weight = new BigDecimal(raw.strip()).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(message);
        }
        if (weight.signum() <= 0) {
            throw new IllegalArgumentException(message);
        }
        return checkMaximum(weight);
    }

    private static BigDecimal checkMaximum(BigDecimal weight) {
        if (weight.compareTo(new BigDecimal("9999.99")) > 0) {
            throw new IllegalArgumentException("net weight must be at most 9999.99");
        }
        return weight;
    }

    private static String two(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String padSerial(String serial) {
        return serial.matches("\\d{1,3}") ? String.format("%04d", Integer.parseInt(serial)) : serial;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
