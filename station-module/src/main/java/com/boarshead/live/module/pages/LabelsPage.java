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
        routes.post("/labels/calibration", r -> {
            try {
                // Removes the label fonts an earlier version sent; the printer ignores names it does not have.
                ctx.hardware().print("^XA^IDE:LBLCOND.TTF^FS^IDE:LBLCONDB.TTF^FS^XZ");
                ctx.hardware().print(calibration());
                return page("Printing the calibration label.");
            } catch (IOException e) {
                return page("Could not print: " + e.getMessage());
            }
        });
    }

    // Each sample sits on lines drawn where the station expects its baseline, cap height and end to be.
    static String calibration() {
        StringBuilder zpl = new StringBuilder("^XA^CI27");
        int baseline = 60;
        for (int size : new int[] {100, 60, 33}) {
            String text = "HAMBURG 0123 Wim";
            LabelFont font = LabelFont.TEXT;
            int width = font.width(text, size);
            int top = baseline - font.capHeight(size);
            baseline += size + 20;
            top += size + 20;
            int h = LabelFont.printerHeight(size);
            zpl.append("^FT40,").append(baseline).append("^A@N,").append(h).append(',').append(h).append(',')
                    .append(font.file()).append("^FD").append(text).append("^FS")
                    .append("^FO40,").append(baseline).append("^GB").append(width).append(",2,2^FS")
                    .append("^FO40,").append(top - 2).append("^GB").append(width).append(",2,2^FS")
                    .append("^FO").append(38 + width).append(',').append(top - 10).append("^GB2,")
                    .append(baseline - top + 20).append(",2^FS");
            baseline += 40;
        }
        return zpl.append("^XZ").toString();
    }

    private Response page(String message) {
        List<Row> rows = catalog.read(ctx.data()).labels().stream()
                .map(l -> new Row(l, LabelPreview.of(l, null))).toList();
        return Response.html(views.page("labels", Map.of("rows", rows, "message", message)));
    }
}
