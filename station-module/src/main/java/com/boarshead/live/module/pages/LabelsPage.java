package com.boarshead.live.module.pages;

import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.Routes;
import com.boarshead.live.module.Catalog;
import com.boarshead.live.module.Views;
import com.boarshead.live.module.print.Label;
import com.boarshead.live.module.print.LabelFont;

import java.io.IOException;

import java.util.List;
import java.util.Map;

public final class LabelsPage {

    public record Row(Label label, LabelPreview.View preview) {
    }

    private final ModuleContext ctx;
    private final Views views;
    private final Catalog.Reader catalog;

    public LabelsPage(ModuleContext ctx, Views views, Catalog.Reader catalog) {
        this.ctx = ctx;
        this.views = views;
        this.catalog = catalog;
    }

    public void register(Routes routes) {
        routes.get("/labels", r -> page(""));
        // ^WD lists stored files with sizes; ~WC prints the configuration label with the firmware version.
        routes.post("/labels/printer-files", r -> {
            try {
                ctx.hardware().print("^XA^WDE:*.*^XZ");
                ctx.hardware().print("~WC");
                ctx.hardware().print(FONT_TEST);
                return page("Printing the printer's file list, configuration label and a font test label.");
            } catch (IOException e) {
                return page("Could not print: " + e.getMessage());
            }
        });
        routes.post("/labels/fonts", r -> {
            try {
                for (LabelFont font : LabelFont.all()) {
                    ctx.hardware().print(font.download());
                }
                return page("Label fonts sent to the printer. It keeps them, so this is needed once per printer.");
            } catch (IOException e) {
                return page("Fonts not sent: " + e.getMessage());
            }
        });
    }

    // Each line tries one way of printing text, so a blank line shows which one the printer rejects.
    private static final String FONT_TEST = "^XA^CI27"
            + "^FO40,40^A0N,40,40^FD1 Built-in font^FS"
            + "^FO40,100^A@N,40,40,E:TT0003M_.TTF^FD2 Zebra TrueType^FS"
            + "^FO40,160^A@N,40,40,E:LBLCOND.TTF^FD3 Label font FO^FS"
            + "^FT40,260^A@N,40,40,E:LBLCOND.TTF^FD4 Label font FT^FS"
            + "^FO40,280^A@N,40,40,E:LBLCONDB.TTF^FD5 Label font bold^FS"
            + "^CWQ,E:LBLCOND.TTF^FO40,340^AQN,40,40^FD6 Label font CW^FS"
            + "^CI28^FO40,400^A@N,40,40,E:LBLCOND.TTF^FD7 Label font UTF-8^FS"
            + "^XZ";

    private Response page(String message) {
        List<Row> rows = catalog.read(ctx.data()).labels().stream()
                .map(l -> new Row(l, LabelPreview.of(l, null))).toList();
        return Response.html(views.page("labels", Map.of("rows", rows, "message", message)));
    }
}
