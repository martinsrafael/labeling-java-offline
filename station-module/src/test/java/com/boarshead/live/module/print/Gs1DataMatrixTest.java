package com.boarshead.live.module.print;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Gs1DataMatrixTest {

    @Test
    void carriesTheSameFieldsAsTheBarcode() {
        List<Zpl.Segment> box = Zpl.gs1Segments(new Zpl.Gs1Fields("90012345678908", "002741", "", "17", "", "LOT1"));

        assertEquals("(01)90012345678908(3202)002741(10)LOT1", Zpl.buildGs1128BarcodeData(box));
        assertEquals("_10190012345678908" + "3202002741" + "10LOT1", Zpl.buildGs1DataMatrixData(box));
    }

    @Test
    void variableLengthFieldBeforeAnotherEndsWithFnc1() {
        List<Zpl.Segment> box = Zpl.gs1Segments(new Zpl.Gs1Fields("90012345678908", "", "", "17", "12345", "LOT_A"));

        assertEquals("_10190012345678908" + "2112345_1" + "10LOT__A", Zpl.buildGs1DataMatrixData(box));
    }

    @Test
    void emptyFieldsGiveNoSymbol() {
        assertEquals("", Zpl.buildGs1DataMatrixData(List.of(Zpl.segment("01", "", 14))));
    }

    @Test
    void estimatesTheSymbolSizeFromTheData() {
        assertEquals(20, LabelRenderer.dataMatrixModules("_10190012345678908320200274110LOT1"));
    }

    @Test
    void printsADataMatrixAtTheItemCorner() {
        Label label = new Label("box", "Box", "box", "4 × 3 in",
                List.of(new LabelItem("2D barcode", 74, 4, 22, null, "M", false, null, null)), null, null, null, null, null);

        String zpl = LabelRenderer.render(label, Map.of("2D barcode", "_10190012345678908320200274110LOT1"));

        assertEquals("^XA^CI27^PW1200^LL900^FO888,36^BXN,13,200,,,,_^FD_10190012345678908320200274110LOT1^FS^XZ", zpl);
    }

    @Test
    void palletBarcodeEndsWithTheBoxCount() throws Exception {
        Label pallet = new com.fasterxml.jackson.databind.ObjectMapper().readValue("""
                {"id":"PL01","name":"Pallet","type":"pallet","size":"4 × 6 in",
                 "layout":[{"field":"Barcode","x":5,"y":5,"w":90,"h":20,"size":"M","bold":false}],
                 "products":"all","plants":"all"}""", Label.class);
        Product p = new Product("52000", "TURKEY", "10042361000005", "Active", false, "LB", 45, 4, 72,
                new java.math.BigDecimal("1"), new java.math.BigDecimal("2.84"));
        LabelData data = LabelDataFactory.build(pallet, p, new Plant("VILLARICA", "UP-Villa Rica", ""),
                new LabelDataFactory.Inputs("", "26030501", "", Map.of()), java.time.LocalDate.of(2026, 3, 5), false,
                new LabelDataFactory.PalletTotals("000423600120000017", 3, new java.math.BigDecimal("30")));

        assertEquals("(00)000423600120000017(02)10042361000005(37)3", data.values().get("Barcode"));
    }
}
