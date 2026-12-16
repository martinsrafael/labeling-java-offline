package com.boarshead.live.kernel.web;

import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.kernel.hardware.SimulatedHardware;
import com.boarshead.live.kernel.module.DevModuleSource;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public final class DevHardwarePage {

    public static final String PATH = "/kernel/dev/hardware";
    public static final String RELOAD = "/kernel/dev/reload";
    private static final List<String> PRINTER_STATES = List.of("ready", "busy", "paused", "offline", "error");

    private final SimulatedHardware hardware;
    private final DevModuleSource module;
    private final CsrfToken csrf;
    private final Supplier<ModuleGeneration> live;

    public DevHardwarePage(SimulatedHardware hardware, DevModuleSource module, CsrfToken csrf,
                           Supplier<ModuleGeneration> live) {
        this.hardware = hardware;
        this.module = module;
        this.csrf = csrf;
        this.live = live;
    }

    public Response handle(Request req) {
        boolean post = req.method().equals("POST");
        if (req.path().equals(RELOAD)) {
            if (!post) {
                return Response.status(405, "Method not allowed");
            }
            module.reload();
            return Response.redirect(PATH);
        }
        if (!post) {
            return Response.html(page());
        }
        Map<String, String> f = req.form();
        if ("scale".equals(f.get("what"))) {
            hardware.setScale(f.get("weight"), "on".equals(f.get("stable")) || "true".equals(f.get("stable")),
                    f.get("error"));
        } else if ("printer".equals(f.get("what"))) {
            hardware.setPrinter(f.get("status"), f.get("detail"));
        }
        return Response.redirect(PATH);
    }

    private String page() {
        ModuleGeneration g = live.get();
        PrinterState printer = hardware.printer();
        StringBuilder h = new StringBuilder();
        h.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>Dev hardware</title>")
                .append("<link rel=\"stylesheet\" href=\"/static/kernel/kernel.css\"></head><body><main>")
                .append("<h1>Dev mode</h1><p><a href=\"/\">Station pages</a> · <a href=\"/support\">Support</a></p>");

        h.append("<h2>Module</h2><p>Live: <b id=\"live-version\">").append(esc(g == null ? "none" : g.version()))
                .append("</b></p><p>Build folder: <code>").append(esc(module.moduleDir().toString())).append("</code><br>")
                .append("UI folder: <code>").append(esc(module.uiDir() == null ? "(none)" : module.uiDir().toString()))
                .append("</code></p><p>Last reload: <span id=\"last-reload\">").append(esc(module.lastResult())).append("</span></p>")
                .append(form(RELOAD, "<button>Reload module</button>"));

        h.append("<h2>Scale</h2>").append(form(PATH, "<input type=\"hidden\" name=\"what\" value=\"scale\">"
                + "<label>Weight (lb) <input name=\"weight\" value=\"" + esc(hardware.weight()) + "\"></label> "
                + "<label><input type=\"checkbox\" name=\"stable\"" + (hardware.stable() ? " checked" : "") + "> stable</label> "
                + "<label>Error <input name=\"error\" value=\"" + esc(hardware.scaleError()) + "\"></label> "
                + "<button>Set scale</button>"));

        StringBuilder options = new StringBuilder();
        for (String s : PRINTER_STATES) {
            options.append("<option").append(s.equals(printer.status()) ? " selected" : "").append('>').append(s).append("</option>");
        }
        h.append("<h2>Printer</h2>").append(form(PATH, "<input type=\"hidden\" name=\"what\" value=\"printer\">"
                + "<label>Status <select name=\"status\">" + options + "</select></label> "
                + "<label>Detail <input name=\"detail\" value=\"" + esc(printer.detail()) + "\"></label> "
                + "<button>Set printer</button>"));

        List<SimulatedHardware.PrintedLabel> printed = hardware.printed();
        h.append("<h2>Printed labels (").append(printed.size()).append(", newest first)</h2>");
        for (SimulatedHardware.PrintedLabel p : printed) {
            h.append("<p>").append(esc(p.at().toString())).append("</p><pre class=\"zpl\">").append(esc(p.zpl())).append("</pre>");
        }
        return h.append("</main></body></html>").toString();
    }

    private String form(String action, String body) {
        return "<form method=\"post\" action=\"" + action + "\"><input type=\"hidden\" name=\"" + CsrfToken.FIELD
                + "\" value=\"" + esc(csrf.value()) + "\">" + body + "</form>";
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
