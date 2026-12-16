package com.boarshead.live.module;

import com.boarshead.live.api.SelfCheckResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.boarshead.live.module.FakeContext.body;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeaturesTest {

    static final String V1 = manifest("v1", 1, false, "none");
    static final String V2_BAD_CHECK = manifest("v2-bad-check", 2, true, "render");
    static final String V2_BAD_RUNTIME = manifest("v2-bad-runtime", 3, true, "print");
    static final String V2 = manifest("v2", 4, true, "none");
    static final String V3 = manifest("v3", 5, false, "none");

    static String manifest(String version, int seq, boolean history, String fault) {
        return """
                {"version":"%s","releaseSeq":%d,"mainClass":"com.boarshead.live.module.StationModuleImpl",
                 "apiVersion":1,"features":{"history":%s,"fault":"%s"}}""".formatted(version, seq, history, fault);
    }

    @Test
    void parse_readsHistoryAndFault() {
        assertEquals(new Features(false, "none", false, false), Features.parse(V1));
        assertEquals(new Features(true, "render", false, false), Features.parse(V2_BAD_CHECK));
        assertEquals(new Features(true, "print", false, false), Features.parse(V2_BAD_RUNTIME));
        assertEquals(new Features(false, "none", false, false), Features.parse("{\"version\":\"x\"}"));
    }

    @Test
    void load_readsTheManifestBuiltIntoTheJar() {
        Features f = Features.load(StationModuleImpl.class.getClassLoader());

        assertTrue(List.of("none", "render", "print").contains(f.fault()));
    }

    @Test
    void v1_hasNoHistoryRoute() throws Exception {
        FakeContext ctx = PrintPageTest.started("v1", Features.parse(V1));

        assertFalse(ctx.gets.containsKey("/history"));
        assertFalse(body(ctx.get("/", Map.of())).contains("href=\"/history\""));
        assertTrue(body(ctx.get("/", Map.of())).contains("href=\"/support\""));
    }

    @Test
    void v2_hasHistoryRoute() throws Exception {
        FakeContext ctx = PrintPageTest.started("v2", Features.parse(V2));
        ctx.db.rows = List.of(Map.of("at", "2026-03-05T14:02:00Z", "epn", "52000", "label_id", "BX01",
                "weight", "12.34", "serial", "17"));

        String history = body(ctx.get("/history", Map.of()));

        assertTrue(ctx.gets.containsKey("/history"));
        assertTrue(body(ctx.get("/", Map.of())).contains("href=\"/history\""));
        assertTrue(history.contains("52000") && history.contains("17"), history);
        assertTrue(ctx.db.queries.getLast().contains("LIMIT 100"));
    }

    @Test
    void v3_hasNoHistoryRouteAgain() throws Exception {
        FakeContext ctx = PrintPageTest.started("v3", Features.parse(V3));

        assertFalse(ctx.gets.containsKey("/history"));
        assertFalse(body(ctx.get("/products", Map.of())).contains("href=\"/history\""));
    }

    @Test
    void renderFault_historyThrows_butSelfCheckPasses() throws Exception {
        FakeContext ctx = new FakeContext("v2-bad-check");
        StationModuleImpl module = new StationModuleImpl(Features.parse(V2_BAD_CHECK), PrintPageTest.CLOCK);
        module.start(ctx);

        assertThrows(IllegalStateException.class, () -> ctx.get("/history", Map.of()));
        assertEquals(200, ctx.get("/", Map.of()).status());
        assertTrue(module.selfCheck(ctx).ok());
    }

    @Test
    void selfCheck_ignoresScaleAndPrinter() throws Exception {
        FakeContext ctx = new FakeContext("v2");
        StationModuleImpl module = new StationModuleImpl(Features.parse(V2), PrintPageTest.CLOCK);
        module.start(ctx);
        ctx.hardware.scale = null;
        ctx.hardware.failWith = new java.io.IOException("unplugged");

        SelfCheckResult r = module.selfCheck(ctx);

        assertTrue(r.ok(), r.message());
        assertTrue(ctx.db.queries.getLast().contains("m_print_history"));
    }
}
