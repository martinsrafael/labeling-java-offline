package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Response;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SupportTestPrintTest {

    private static final String ZPL = "^XA^FO50,50^BCN,100,N,N,N,D^FD(01)90012345678908>8(10)A1^FS^XZ";

    @TempDir
    Path dir;

    private static String body(Response r) {
        return new String(r.body(), StandardCharsets.UTF_8);
    }

    @Test
    void pastedZplGoesToThePrinterUnchanged() throws Exception {
        Fixture f = new Fixture(dir);
        List<String> printed = new ArrayList<>();
        f.printer(printed, null);
        Response r = f.router.route(Fixture.post("/support/print", Map.of("_csrf", f.csrf.value(), "zpl", ZPL)));
        assertEquals(200, r.status());
        assertEquals(List.of(ZPL), printed);
        assertTrue(body(r).contains("Sent " + ZPL.length() + " characters to the printer"));
        assertTrue(body(r).contains("&gt;8(10)A1"));
    }

    @Test
    void rulerButtonPrintsTheRuler() throws Exception {
        Fixture f = new Fixture(dir);
        List<String> printed = new ArrayList<>();
        f.printer(printed, null);
        f.router.route(Fixture.post("/support/print", Map.of("_csrf", f.csrf.value(), "zpl", "", "ruler", "1")));
        assertEquals(List.of(com.boarshead.live.kernel.hardware.PrintOffset.ruler(300)), printed);
    }

    @Test
    void printerFailureIsShown() throws Exception {
        Fixture f = new Fixture(dir);
        f.printer(new ArrayList<>(), "printer is offline");
        Response r = f.router.route(Fixture.post("/support/print", Map.of("_csrf", f.csrf.value(), "zpl", ZPL)));
        assertTrue(body(r).contains("Not sent: printer is offline"));
    }

    @Test
    void emptyZplIsNotSent() throws Exception {
        Fixture f = new Fixture(dir);
        List<String> printed = new ArrayList<>();
        f.printer(printed, null);
        Response r = f.router.route(Fixture.post("/support/print", Map.of("_csrf", f.csrf.value(), "zpl", "  ")));
        assertTrue(printed.isEmpty());
        assertTrue(body(r).contains("Paste some ZPL first"));
    }

    @Test
    void postWithoutTokenIsRefused() throws Exception {
        Fixture f = new Fixture(dir);
        List<String> printed = new ArrayList<>();
        f.printer(printed, null);
        assertEquals(403, f.router.route(Fixture.post("/support/print", Map.of("zpl", ZPL))).status());
        assertTrue(printed.isEmpty());
    }

    @Test
    void supportPageWithoutAPrinterHasNoBox() throws Exception {
        Fixture f = new Fixture(dir);
        assertFalse(body(f.router.route(Fixture.get("/support"))).contains("Send test ZPL"));
    }

    @Test
    void shiftHelpCountsDotsAtTheStationsResolution() throws Exception {
        Fixture f = new Fixture(dir);
        f.printer(new ArrayList<>(), null, 203);
        String page = body(f.router.route(Fixture.get("/support")));
        assertTrue(page.contains("a 4 in label is <span>812</span> dots wide"), page);
        assertTrue(page.contains("at <span>8</span> dots per mm"), page);
    }
}
