package com.boarshead.live.kernel.hardware;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeightLineParserTest {

    private static double lb(String line) {
        return WeightLineParser.parseAsciiWeightLine(line).orElseThrow().lb();
    }

    @Test
    void readsPoundsWithOrWithoutTheUnit() {
        assertEquals(6.02, lb("6.02"));
        assertEquals(6.02, lb("6.02 LB"));
        assertEquals(6.02, lb("+006.02lbs"));
    }

    @Test
    void integerReadingsHaveTwoImpliedDecimalPlaces() {
        assertEquals(43.30, lb("4330"));
        assertEquals(-43.30, lb("-4330"));
        assertEquals(6.00, lb("600 lb"));
        assertEquals(0.01, lb("1"));
    }

    @Test
    void acceptsZeroWithOrWithoutDecimalPoint() {
        for (String line : new String[] {"0", "0000", "0.00", "+0", "-0"}) {
            assertEquals(0.0, lb(line));
        }
    }

    @Test
    void metricReadingsAreNotWeights() {
        assertTrue(WeightLineParser.parseAsciiWeightLine("+00125.50 kg").isEmpty());
        assertTrue(WeightLineParser.parseAsciiWeightLine("4331 g").isEmpty());
    }

    @Test
    void returnsEmptyForNonNumericLines() {
        assertTrue(WeightLineParser.parseAsciiWeightLine("ST,GS,").isEmpty());
        assertTrue(WeightLineParser.parseAsciiWeightLine("").isEmpty());
        assertTrue(WeightLineParser.parseAsciiWeightLine("   ").isEmpty());
        assertTrue(WeightLineParser.parseAsciiWeightLine(null).isEmpty());
    }
}
