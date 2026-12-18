package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Response;
import com.boarshead.live.kernel.hardware.HardwareControl;
import com.boarshead.live.kernel.host.Autostart;
import com.boarshead.live.kernel.hardware.PortChoice;
import com.boarshead.live.kernel.state.KernelState;
import com.boarshead.live.kernel.state.SerialSettings;
import com.boarshead.live.kernel.sync.SyncInfo;
import com.boarshead.live.kernel.sync.SyncInterval;
import com.boarshead.live.kernel.sync.SyncStatus;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SetupPage {

    private static final String ERROR_PREFIX = "error: ";
    private static final String NETWORK = "network";
    private static final String TCP = "tcp:";
    private static final Duration SCALE_SETTLE = Duration.ofSeconds(2);

    private final Views views;
    private final KernelState state;
    private final CsrfToken csrf;
    private final HardwareControl hardware;
    private final ManifestProbe probe;
    private final SyncStatus sync;

    public SetupPage(Views views, KernelState state, CsrfToken csrf, HardwareControl hardware, ManifestProbe probe,
                     SyncStatus sync) {
        this.views = views;
        this.state = state;
        this.csrf = csrf;
        this.hardware = hardware;
        this.probe = probe;
        this.sync = sync;
    }

    public Response show(Request req) {
        Map<String, String> values = fromState();
        Map<String, Object> extra = new HashMap<>();
        extra.put("saved", "1".equals(req.query().get("saved")));
        return render(values, extra);
    }

    public Response save(Request req) {
        Map<String, String> values = fromForm(req.form());
        Map<String, Object> extra = new HashMap<>();
        String stationId = values.get("stationId").strip();
        // modules build identifiers from it (a pallet SSCC holds it in 3 digits), so it must be a number no other station uses
        if (!stationId.isEmpty() && !stationId.matches("[1-9][0-9]{0,2}")) {
            extra.put("stationIdError", "Station id must be a number from 1 to 999, different on every station");
            return render(values, extra);
        }
        SerialSettings scale;
        SerialSettings printer;
        try {
            scale = new SerialSettings(values.get("scalePort"), Integer.parseInt(values.get("scaleBaud")),
                    values.get("scaleFraming"), values.get("scaleDelimiter"), "none", readTimeout(values));
            printer = new SerialSettings(printerPort(values), Integer.parseInt(values.get("printerBaud")),
                    values.get("printerFraming"), "", values.get("printerFlow"), SerialSettings.DEFAULT_READ_TIMEOUT_MS,
                    shift(values, "printerShiftRight"), shift(values, "printerShiftDown"),
                    Integer.parseInt(values.get("printerDpi")), values.get("printerFont"));
        } catch (NumberFormatException e) {
            extra.put("baudError", "Baud rate must be a whole number");
            return render(values, extra);
        }
        if (NETWORK.equals(values.get("printerConnection"))
                && !values.get("printerAddress").strip().matches("[A-Za-z0-9.\\-]+(:[0-9]{1,5})?")) {
            extra.put("printerError", "Enter the printer's IP address, for example 192.168.1.50 or 192.168.1.50:9100");
            return render(values, extra);
        }
        if (Math.abs(printer.shiftRightDots()) > SerialSettings.MAX_SHIFT_RIGHT_DOTS
                || Math.abs(printer.shiftDownDots()) > SerialSettings.MAX_SHIFT_DOWN_DOTS) {
            extra.put("printerShiftError", "Move right must be -" + SerialSettings.MAX_SHIFT_RIGHT_DOTS + " to "
                    + SerialSettings.MAX_SHIFT_RIGHT_DOTS + " dots and move down -" + SerialSettings.MAX_SHIFT_DOWN_DOTS
                    + " to " + SerialSettings.MAX_SHIFT_DOWN_DOTS + " dots");
            return render(values, extra);
        }
        if (scale.readTimeoutMs() < SerialSettings.MIN_READ_TIMEOUT_MS
                || scale.readTimeoutMs() > SerialSettings.MAX_READ_TIMEOUT_MS) {
            extra.put("scaleTimeoutError", "Read timeout must be " + SerialSettings.MIN_READ_TIMEOUT_MS + " to "
                    + SerialSettings.MAX_READ_TIMEOUT_MS + " ms");
            return render(values, extra);
        }
        long syncEvery;
        try {
            syncEvery = SyncInterval.seconds(values.get("syncEvery"), values.get("syncUnit"));
        } catch (IllegalArgumentException e) {
            extra.put("syncError", e.getMessage());
            return render(values, extra);
        }
        if (Autostart.offered() && form(req, "autostartShown")) {
            try {
                Autostart.set(form(req, "autostart"));
            } catch (RuntimeException e) {
                extra.put("autostartError", "Could not change auto-start: " + e.getMessage());
            }
        }
        String url = values.get("serverUrl").strip();
        state.setServerUrl(url.isEmpty() ? null : url);
        state.setStationId(values.get("stationId").strip());
        state.setUp(values.get("up").strip());
        state.setAutoSync("on".equals(values.get("autoSync")));
        state.setSyncEverySeconds(syncEvery);
        state.saveScaleSettings(scale);
        state.savePrinterSettings(printer);
        try {
            hardware.apply(scale, printer);
        } catch (RuntimeException e) {
            extra.put("hardwareError", String.valueOf(e.getMessage()));
            return render(values, extra);
        }
        Map<String, Object> problems = portProblems(scale, printer);
        if (problems.isEmpty() && !extra.containsKey("autostartError")) {
            return Response.redirect("/setup?saved=1");
        }
        extra.putAll(problems);
        extra.put("saved", true);
        return render(values, extra);
    }

    private static String printerPort(Map<String, String> values) {
        return NETWORK.equals(values.get("printerConnection"))
                ? TCP + values.get("printerAddress").strip()
                : values.get("printerPort");
    }

    private static int readTimeout(Map<String, String> values) {
        try {
            return Integer.parseInt(values.get("scaleReadTimeout").strip());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int shift(Map<String, String> values, String key) {
        String raw = values.get(key).strip();
        try {
            return raw.isEmpty() ? 0 : Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static boolean form(Request req, String key) {
        return req.form().containsKey(key);
    }

    private Map<String, Object> portProblems(SerialSettings scale, SerialSettings printer) {
        Map<String, Object> problems = new HashMap<>();
        if (configured(scale)) {
            String status = settledScaleStatus();
            if (status != null && status.startsWith(ERROR_PREFIX)) {
                problems.put("scaleError", status.substring(ERROR_PREFIX.length()));
            }
        }
        if (configured(printer)) {
            PrinterState p = hardware.printer();
            if (p != null && ("offline".equals(p.status()) || "error".equals(p.status()))) {
                problems.put("printerError", p.detail());
            }
        }
        return problems;
    }

    // the scale opens on its reader thread, so its port error arrives shortly after apply returns
    private String settledScaleStatus() {
        long deadline = System.nanoTime() + SCALE_SETTLE.toNanos();
        String status = hardware.scale().status();
        while ("connecting".equals(status) && System.nanoTime() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            status = hardware.scale().status();
        }
        return status;
    }

    private static boolean configured(SerialSettings s) {
        return s.port() != null && !s.port().isBlank();
    }

    public Response testConnection(Request req) {
        Map<String, String> values = fromForm(req.form());
        String url = values.get("serverUrl").strip();
        String stationId = values.get("stationId").strip();
        Map<String, Object> extra = new HashMap<>();
        if (url.isEmpty() || stationId.isEmpty()) {
            extra.put("testResult", url.isEmpty() ? "Enter the server URL first" : "Enter the station id first");
            extra.put("testOk", false);
            return render(values, extra);
        }
        String error = probe.check(url, stationId);
        extra.put("testResult", error == null ? "Connection OK" : "Connection failed: " + error);
        extra.put("testOk", error == null);
        return render(values, extra);
    }

    public Response syncNow(Request req) {
        Map<String, String> values = fromForm(req.form());
        Map<String, Object> extra = new HashMap<>();
        if (state.serverUrl() == null || state.stationId() == null || state.stationId().isBlank()) {
            extra.put("syncResult", "Save the server URL and station id first");
            extra.put("syncOk", false);
            return render(values, extra);
        }
        SyncInfo info = sync.syncNow();
        boolean ok = info.online() && info.lastError() == null;
        extra.put("syncOk", ok);
        if (ok) {
            extra.put("syncResult", "Synced. Data version " + (info.dataVersion() == null ? "none" : info.dataVersion()));
        } else {
            String why = info.lastError() == null ? "the server did not answer" : info.lastError();
            extra.put("syncResult", "Sync failed: " + why);
        }
        return render(values, extra);
    }

    private Response render(Map<String, String> values, Map<String, Object> extra) {
        Map<String, Object> model = new HashMap<>(extra);
        model.put("v", values);
        model.put("csrf", csrf.value());
        model.put("autostartSupported", Autostart.offered());
        if (Autostart.offered()) {
            Autostart.State auto = Autostart.state();
            model.put("autostartEnabled", auto.enabled());
            model.put("autostartCommand", auto.command());
        }
        upOptions(values, model);
        model.put("syncUnits", SyncInterval.UNITS);
        SyncInfo info = sync.info();
        model.put("lastSync", info.syncedAt() == null ? "never" : info.syncedAt().toString());
        model.put("scalePorts", portOptions(values.get("scalePort")));
        model.put("printerPorts", portOptions(values.get("printerPort")));
        return Response.html(views.render("setup", model));
    }

    private void upOptions(Map<String, String> values, Map<String, Object> model) {
        String url = values.get("serverUrl").strip();
        String stationId = values.get("stationId").strip();
        String chosen = values.get("up").strip();
        List<ManifestProbe.Up> ups = new ArrayList<>();
        if (url.isEmpty() || stationId.isEmpty()) {
            model.put("upNote", "Enter the server URL and station id, then press Test connection to load the UPs.");
        } else {
            try {
                ups.addAll(probe.ups(url, stationId));
            } catch (Exception e) {
                String why = e.getMessage() == null ? "the server did not answer" : e.getMessage();
                model.put("upNote", "Could not load the UPs from the server (" + why + "). The UP can only be changed while the server is reachable.");
            }
        }
        if (!chosen.isEmpty() && ups.stream().noneMatch(u -> u.code().equals(chosen))) {
            ups.add(new ManifestProbe.Up(chosen, chosen + (model.containsKey("upNote") ? "" : " (not on the server)")));
        }
        model.put("ups", ups);
    }

    private List<PortChoice> portOptions(String selected) {
        List<PortChoice> ports = new ArrayList<>(hardware.ports());
        if (selected != null && !selected.isBlank() && ports.stream().noneMatch(p -> p.id().equals(selected))) {
            ports.add(new PortChoice(selected, selected + " (not detected)"));
        }
        return ports;
    }

    private Map<String, String> fromState() {
        SerialSettings scale = state.scaleSettings();
        SerialSettings printer = state.printerSettings();
        Map<String, String> v = new HashMap<>();
        v.put("serverUrl", nullToEmpty(state.serverUrl()));
        v.put("stationId", nullToEmpty(state.stationId()));
        v.put("up", nullToEmpty(state.up()));
        long every = state.syncEverySeconds();
        v.put("autoSync", state.autoSync() ? "on" : "off");
        v.put("syncEvery", Long.toString(SyncInterval.amount(every)));
        v.put("syncUnit", SyncInterval.unit(every));
        v.put("scalePort", scale.port());
        v.put("scaleBaud", Integer.toString(scale.baud()));
        v.put("scaleFraming", scale.framing());
        v.put("scaleDelimiter", scale.delimiter());
        v.put("scaleReadTimeout", Integer.toString(scale.readTimeoutMs()));
        boolean network = printer.port().startsWith(TCP);
        v.put("printerConnection", network ? NETWORK : "serial");
        v.put("printerAddress", network ? printer.port().substring(TCP.length()) : "");
        v.put("printerPort", network ? "" : printer.port());
        v.put("printerDpi", Integer.toString(printer.dpi()));
        v.put("printerFont", printer.font());
        v.put("printerBaud", Integer.toString(printer.baud()));
        v.put("printerFraming", printer.framing());
        v.put("printerFlow", printer.flowControl());
        v.put("printerShiftRight", Integer.toString(printer.shiftRightDots()));
        v.put("printerShiftDown", Integer.toString(printer.shiftDownDots()));
        return v;
    }

    private Map<String, String> fromForm(Map<String, String> form) {
        Map<String, String> v = fromState();
        for (String key : List.copyOf(v.keySet())) {
            if (form.containsKey(key)) {
                v.put(key, form.get(key));
            }
        }
        if (form.containsKey("syncShown")) {
            v.put("autoSync", form.containsKey("autoSync") ? "on" : "off");
        }
        return v;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
