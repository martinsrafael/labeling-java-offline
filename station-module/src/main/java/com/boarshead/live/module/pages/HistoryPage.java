package com.boarshead.live.module.pages;

import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.Routes;
import com.boarshead.live.module.Features;
import com.boarshead.live.module.Views;

import java.util.Map;

public final class HistoryPage {

    private final ModuleContext ctx;
    private final Views views;
    private final Features features;

    public HistoryPage(ModuleContext ctx, Views views, Features features) {
        this.ctx = ctx;
        this.views = views;
        this.features = features;
    }

    public void register(Routes routes) {
        routes.get("/history", r -> {
            if (features.renderFault()) {
                throw new IllegalStateException("history page fault built into " + ctx.moduleVersion());
            }
            var rows = ctx.db().query(
                    "SELECT at, epn, label_id, weight, serial FROM m_print_history ORDER BY id DESC LIMIT 100");
            return Response.html(views.page("history", Map.of("rows", rows)));
        });
    }
}
