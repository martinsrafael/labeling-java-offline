package com.boarshead.live.kernel.hardware;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class WeightLineParser {

    record ParsedWeight(double lb, boolean stable) {
    }

    // Stations weigh in pounds only; a line in kg or g means the scale is set up wrong, so it is not read as a weight.
    private static final Pattern ASCII_WEIGHT =
            Pattern.compile("^([+-]?)(\\d+\\.?\\d*)\\s*(lbs?|kg|g)?", Pattern.CASE_INSENSITIVE);

    private WeightLineParser() {
    }

    static Optional<ParsedWeight> parseAsciiWeightLine(String line) {
        if (line == null) {
            return Optional.empty();
        }
        Matcher m = ASCII_WEIGHT.matcher(line.strip());
        if (!m.lookingAt()) {
            return Optional.empty();
        }
        String unit = m.group(3);
        if (unit != null && !unit.toLowerCase(Locale.ROOT).startsWith("lb")) {
            return Optional.empty();
        }
        String number = m.group(2);
        double value = Double.parseDouble(number);
        if (!number.contains(".")) {
            value /= 100;
        }
        double lb = ("-".equals(m.group(1)) ? -1 : 1) * value;
        return Optional.of(new ParsedWeight(Math.round(lb * 100) / 100.0, true));
    }
}
