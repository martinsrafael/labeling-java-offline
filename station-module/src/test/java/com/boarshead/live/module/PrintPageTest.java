package com.boarshead.live.module;

import com.boarshead.live.api.Response;
import com.boarshead.live.api.ScaleReading;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static com.boarshead.live.module.FakeContext.body;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrintPageTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-05T14:02:00Z"), ZoneOffset.UTC);
    static final Map<String, String> FORM = Map.of("product", "52000", "label", "BX01", "plant", "VILLARICA",
            "lot", "260305", "custom.CF1", "L7");

    static FakeContext started(String version, Features features) throws Exception {
        FakeContext ctx = new FakeContext(version);
        new StationModuleImpl(features, CLOCK).start(ctx);
        return ctx;
    }

    @Test
    void print_buildsZplWithProductAndWeight() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));

        Response r = ctx.post("/print", FORM);

        assertEquals(200, r.status());
        assertEquals(1, ctx.hardware.printed.size());
        String zpl = ctx.hardware.printed.getFirst();
        assertTrue(zpl.startsWith("^XA") && zpl.endsWith("^XZ"), zpl);
        assertTrue(zpl.contains("OVENGOLD ROASTED TURKEY BREAST"), zpl);
        assertTrue(zpl.contains("NET WT 12.34 LB"), zpl);
        assertTrue(zpl.contains("LOT 260305"), zpl);
        assertTrue(zpl.contains("S/N 260305-0001"), zpl);
        assertTrue(zpl.contains("LINE L7"), zpl);
        assertTrue(ctx.db.updates.isEmpty(), "v1 has no history table");
        assertTrue(ctx.printFailures.isEmpty());
    }

    @Test
    void print_v2_insertsHistoryRow() throws Exception {
        FakeContext ctx = started("v2", Features.parse(FeaturesTest.V2));

        ctx.post("/print", FORM);

        assertEquals(1, ctx.db.updates.size());
        FakeContext.Update u = ctx.db.updates.getFirst();
        assertTrue(u.sql().startsWith("INSERT INTO m_print_history(at, epn, label_id, weight, serial)"), u.sql());
        assertEquals(List.of("2026-03-05T14:02:00Z", "52000", "BX01", "12.34", "1"), u.args());
    }

    @Test
    void print_failure_reportsAndShowsMessage() throws Exception {
        FakeContext ctx = started("v2", Features.parse(FeaturesTest.V2));
        ctx.hardware.failWith = new IOException("printer offline");

        Response r = ctx.post("/print", FORM);

        assertEquals(200, r.status());
        assertTrue(body(r).contains("Print didn&#39;t go through, press Print again"), body(r));
        assertEquals(1, ctx.printFailures.size());
        assertTrue(ctx.printFailures.getFirst().contains("printer offline"));
        assertTrue(ctx.db.updates.isEmpty(), "a failed print is not history");
    }

    @Test
    void failedPrint_reRendersTypedCustomValue() throws Exception {
        FakeContext ctx = started("v2", Features.parse(FeaturesTest.V2));
        ctx.hardware.failWith = new IOException("printer offline");

        String page = body(ctx.post("/print", FORM));

        assertTrue(page.contains("name=\"custom.CF1\""), page);
        assertTrue(customInput(page).contains("value=\"L7\""), customInput(page));
    }

    @Test
    void successfulPrint_reRendersTypedCustomValue() throws Exception {
        FakeContext ctx = started("v2", Features.parse(FeaturesTest.V2));

        String page = body(ctx.post("/print", FORM));

        assertEquals(1, ctx.hardware.printed.size());
        assertTrue(customInput(page).contains("value=\"L7\""), customInput(page));
    }

    @Test
    void fieldsFragment_startsEmpty() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));

        String fields = body(ctx.get("/fragments/fields", Map.of("label", "BX01")));

        assertFalse(customInput(fields).matches("(?s).*value=\"[^\"]+\".*"), "an empty field lets live-update.js restore it");
    }

    private static String customInput(String html) {
        int start = html.lastIndexOf("<input", html.indexOf("name=\"custom.CF1\""));
        return html.substring(start, html.indexOf('>', start) + 1);
    }

    @Test
    void printFault_throwsBeforePrinting() throws Exception {
        FakeContext ctx = started("v2-bad-runtime", Features.parse(FeaturesTest.V2_BAD_RUNTIME));

        assertThrows(IllegalStateException.class, () -> ctx.post("/print", FORM));

        assertTrue(ctx.hardware.printed.isEmpty());
        assertTrue(ctx.printFailures.isEmpty());
    }

    @Test
    void deletedProduct_showsNoLongerAvailable() throws Exception {
        FakeContext ctx = started("v2", Features.parse(FeaturesTest.V2));
        assertTrue(body(ctx.get("/", Map.of())).contains("value=\"52000\""));
        ctx.products = "[" + FakeContext.PRODUCTS.substring(FakeContext.PRODUCTS.indexOf("{\"epn\":\"162760\""));

        Response r = ctx.post("/print", FORM);
        Response preview = ctx.get("/fragments/preview", Map.of("product", "52000", "label", "BX01"));

        assertEquals(200, r.status());
        String page = body(r);
        assertTrue(page.contains("That product is no longer available"), page);
        String productSelect = page.substring(page.indexOf("name=\"product\""), page.indexOf("</select>", page.indexOf("name=\"product\"")));
        assertFalse(productSelect.contains("selected"), productSelect);
        assertFalse(productSelect.contains("52000"), productSelect);
        assertTrue(ctx.hardware.printed.isEmpty());
        assertTrue(ctx.printFailures.isEmpty());
        assertEquals(200, preview.status());
        assertTrue(body(preview).contains("That product is no longer available"));
    }

    @Test
    void unstableWeight_printButtonDisabled() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));
        ctx.hardware.scale = new ScaleReading("12.34", "lb", false, "connected", Instant.now());

        String unstable = body(ctx.get("/fragments/weight", Map.of()));
        Response r = ctx.post("/print", FORM);
        ctx.hardware.scale = new ScaleReading("12.34", "lb", true, "connected", Instant.now());
        String stable = body(ctx.get("/fragments/weight", Map.of()));
        ctx.hardware.scale = new ScaleReading("0.00", "lb", true, "connected", Instant.now());
        String zero = body(ctx.get("/fragments/weight", Map.of()));

        assertTrue(unstable.contains("data-printable=\"false\""), unstable);
        assertTrue(stable.contains("data-printable=\"true\""), stable);
        assertTrue(zero.contains("data-printable=\"false\""), zero);
        assertTrue(stable.contains("12.34"), stable);
        assertEquals(200, r.status());
        assertTrue(ctx.hardware.printed.isEmpty());
        assertTrue(ctx.printFailures.isEmpty());
    }

    @Test
    void weightFragment_leavesPrintButtonOutOfThePolledElement() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));
        ctx.hardware.scale = new ScaleReading("12.34", "lb", false, "connected", Instant.now());

        String fragment = body(ctx.get("/fragments/weight", Map.of()));
        String page = body(ctx.get("/", Map.of()));

        assertFalse(fragment.contains("print-button"), fragment);
        assertFalse(fragment.contains("<button"), fragment);
        String polled = page.substring(page.indexOf("id=\"weight\""), page.indexOf("id=\"print-button\""));
        assertEquals(2, polled.split("</div>", -1).length - 1, "the readout and #weight both close before the button");
        assertTrue(page.matches("(?s).*<button[^>]*id=\"print-button\"[^>]*disabled.*"), page);
    }

    @Test
    void pagesWorkWithNoDataAndNoScale() throws Exception {
        FakeContext ctx = started("v2", Features.parse(FeaturesTest.V2));
        ctx.products = "[]";
        ctx.labels = "[]";
        ctx.plants = "[]";
        ctx.hardware.scale = null;

        for (String path : ctx.gets.keySet()) {
            Response r = ctx.get(path, Map.of());
            assertEquals(200, r.status(), path);
            assertTrue(r.body().length > 0, path);
        }
    }

    @Test
    void readOnlyPages_listSyncedData() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));

        String products = body(ctx.get("/products", Map.of()));
        String labels = body(ctx.get("/labels", Map.of()));

        assertTrue(products.contains("FRENCH ONION DIP 12OZ"), products);
        assertTrue(labels.contains("Box label") && labels.contains("class=\"label-preview\""), labels);
        assertTrue(labels.contains("Line"), "custom field boxes show the field name");
    }

    @Test
    void printPage_hasKernelHooksAndKeptForm() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));

        String page = body(ctx.get("/", Map.of()));

        assertTrue(page.contains("<meta name=\"module-version\" content=\"v1\">"), page);
        assertTrue(page.contains("/static/kernel/live-update.js"));
        assertTrue(page.contains("data-keep"));
        assertTrue(page.contains("value=\"260305\""), "lot is prefilled with yyMMdd");
        assertTrue(page.contains("hx-get=\"/fragments/weight\"") && page.contains("every 1s"));
    }

    @Test
    void fieldsFragment_hasOneInputPerCustomField() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));

        String fields = body(ctx.get("/fragments/fields", Map.of("label", "BX01")));

        assertTrue(fields.contains("name=\"custom.CF1\""), fields);
        assertTrue(fields.contains("maxlength=\"10\""), fields);
    }

    @Test
    void preview_showsLabelValues() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));

        String preview = body(ctx.get("/fragments/preview", Map.of("product", "52000", "label", "BX01",
                "plant", "VILLARICA", "lot", "260305")));

        assertTrue(preview.contains("OVENGOLD ROASTED TURKEY BREAST"), preview);
        assertTrue(preview.contains("NET WT 12.34 LB"), preview);
    }

    static final Features PALLETS = new Features(true, "none", false, true);

    @Test
    void palletIsOpenedOnlyAfterTheFirstBoxPrints() throws Exception {
        FakeContext ctx = started("v6", PALLETS);
        ctx.hardware.failWith = new IOException("printer offline");

        ctx.post("/print", FORM);

        assertTrue(ctx.db.updates.stream().noneMatch(u -> u.sql().contains("m_pallet") || u.sql().contains("m_box")),
                ctx.db.updates.toString());

        ctx.hardware.failWith = null;
        ctx.post("/print", FORM);

        List<String> sql = ctx.db.updates.stream().map(FakeContext.Update::sql).toList();
        assertTrue(sql.stream().anyMatch(q -> q.startsWith("INSERT INTO m_pallet")), sql.toString());
        assertTrue(sql.stream().anyMatch(q -> q.startsWith("INSERT INTO m_box")), sql.toString());
    }

    @Test
    void blankLotIsResolvedOnceForBoxAndPallet() throws Exception {
        FakeContext ctx = started("v6", PALLETS);
        Map<String, String> form = new java.util.HashMap<>(FORM);
        form.put("lot", " ");

        ctx.post("/print", form);

        assertTrue(ctx.hardware.printed.getFirst().contains("LOT 26030501"), ctx.hardware.printed.getFirst());
        FakeContext.Update pallet = ctx.db.updates.stream().filter(u -> u.sql().startsWith("INSERT INTO m_pallet"))
                .findFirst().orElseThrow();
        assertEquals("26030501", pallet.args().get(3));
    }

    @Test
    void palletLabelIsRefusedWithoutThePalletsFeature() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));
        ctx.labels = ctx.labels.replace("\"id\":\"BX01\",\"name\":\"Box label\",\"type\":\"box\"",
                "\"id\":\"BX01\",\"name\":\"Box label\",\"type\":\"pallet\"");

        Response r = ctx.post("/print", FORM);

        assertTrue(ctx.hardware.printed.isEmpty());
        assertTrue(body(r).contains("does not print pallet labels"), body(r));
    }

    @Test
    void palletSsccCarriesTheStationNumber() throws Exception {
        FakeContext ctx = started("v6", PALLETS);

        ctx.post("/print", FORM);

        FakeContext.Update pallet = ctx.db.updates.stream().filter(u -> u.sql().startsWith("INSERT INTO m_pallet"))
                .findFirst().orElseThrow();
        assertTrue(pallet.args().getFirst().toString().startsWith("00042360012"), pallet.args().toString());
    }

    @Test
    void palletIsRefusedBeforePrintingWhenTheStationIdIsNotANumber() throws Exception {
        FakeContext ctx = started("v6", PALLETS);
        ctx.stationId = "packing-line-2";

        Response r = ctx.post("/print", FORM);

        assertTrue(ctx.hardware.printed.isEmpty());
        assertTrue(body(r).contains("station id from 1 to 999"), body(r));
    }

    @Test
    void labelWithUnreadableSize_isRefusedWithoutCountingAPrinterFailure() throws Exception {
        FakeContext ctx = started("v1", Features.parse(FeaturesTest.V1));
        ctx.labels = ctx.labels.replace("\"size\":\"4 × 3 in\"", "\"size\":\"4x3\"");

        Response r = ctx.post("/print", FORM);

        assertTrue(ctx.hardware.printed.isEmpty());
        assertTrue(ctx.printFailures.isEmpty());
        assertTrue(body(r).contains("Label BX01 has a size this station cannot read (4x3)"), body(r));
    }

}
