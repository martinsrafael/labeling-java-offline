package com.boarshead.live.kernel.hardware;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.kernel.db.KernelDb;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.sync.SyncStatus;
import com.boarshead.live.kernel.web.CsrfToken;
import com.boarshead.live.kernel.web.Router;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SetupPortErrorTest {

    @TempDir
    Path dir;

    @Test
    void portErrorsAreShownNextToTheirFieldsAndSettingsAreSaved() throws Exception {
        HardwareServiceTest.FakePorts fake = new HardwareServiceTest.FakePorts();
        fake.missing.add("COM3");
        fake.missing.add("COM4");
        HardwareService hardware = new HardwareService(fake);
        KernelDb db = KernelDb.open(dir.resolve("k.db"));
        KernelState state = new KernelState(db);
        CsrfToken csrf = new CsrfToken();
        Router router = new Router(state, db, csrf, hardware, SyncStatus.NONE, (url, id) -> null);

        Response r = router.route(new Request("POST", "/setup", Map.of(), form(csrf), Map.of()));

        assertEquals(200, r.status());
        String html = new String(r.body(), StandardCharsets.UTF_8);
        assertTrue(html.contains("Saved."), html);
        assertTrue(Pattern.compile("(?s)name=\"scalePort\".*?</select>\\s*</label>\\s*<span class=\"error\">COM3: The system cannot find")
                .matcher(html).find(), html);
        assertTrue(Pattern.compile("(?s)name=\"printerPort\".*?</select>\\s*</label>\\s*<span class=\"error\">COM4: The system cannot find")
                .matcher(html).find(), html);
        assertEquals("COM3", state.scaleSettings().port());
        assertEquals("COM4", state.printerSettings().port());
    }

    @Test
    void workingPortsRedirectAsBefore() throws Exception {
        HardwareService hardware = new HardwareService(new HardwareServiceTest.FakePorts());
        KernelDb db = KernelDb.open(dir.resolve("k.db"));
        CsrfToken csrf = new CsrfToken();
        Router router = new Router(new KernelState(db), db, csrf, hardware, SyncStatus.NONE, (url, id) -> null);

        Response r = router.route(new Request("POST", "/setup", Map.of(), form(csrf), Map.of()));

        assertEquals(303, r.status());
    }

    private static Map<String, String> form(CsrfToken csrf) {
        Map<String, String> m = new HashMap<>();
        m.put("_csrf", csrf.value());
        m.put("serverUrl", "http://srv:4000");
        m.put("stationId", "9");
        m.put("scalePort", "COM3");
        m.put("scaleBaud", "9600");
        m.put("scaleFraming", "8N1");
        m.put("scaleDelimiter", "CRLF");
        m.put("printerPort", "COM4");
        m.put("printerBaud", "9600");
        m.put("printerFraming", "8N1");
        m.put("printerFlow", "none");
        return m;
    }
}
