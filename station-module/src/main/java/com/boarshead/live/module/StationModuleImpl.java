package com.boarshead.live.module;

import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.SelfCheckResult;
import com.boarshead.live.api.StationModule;
import com.boarshead.live.module.pages.HistoryPage;
import com.boarshead.live.module.pages.LabelsPage;
import com.boarshead.live.module.pages.PrintPage;
import com.boarshead.live.module.pages.ProductsPage;

import java.time.Clock;
import java.util.Map;

public final class StationModuleImpl implements StationModule {

    private final Features features;
    private final Clock clock;
    private Views views;

    public StationModuleImpl() {
        this(Features.load(StationModuleImpl.class.getClassLoader()), Clock.systemDefaultZone());
    }

    StationModuleImpl(Features features, Clock clock) {
        this.features = features;
        this.clock = clock;
    }

    @Override
    public void start(ModuleContext ctx) {
        views = new Views(ctx.moduleVersion(), features);
        Catalog.Reader catalog = new Catalog.Reader();
        new PrintPage(ctx, views, catalog, features, clock).register(ctx.routes());
        new ProductsPage(ctx, views, catalog, features).register(ctx.routes());
        new LabelsPage(ctx, views, catalog).register(ctx.routes());
        if (features.history()) {
            new HistoryPage(ctx, views, features).register(ctx.routes());
        }
    }

    // Scale and printer state stay out of this check: an unplugged cable must not mark a good release bad.
    @Override
    public SelfCheckResult selfCheck(ModuleContext ctx) {
        try {
            if (views.fragment("layout", "nav", Map.of()).isBlank()) {
                return new SelfCheckResult(false, "templates render empty");
            }
            if (features.history()) {
                ctx.db().query("SELECT count(*) AS n FROM m_print_history");
            }
            if (features.pallets()) {
                ctx.db().query("SELECT count(*) AS n FROM m_pallet");
                ctx.db().query("SELECT count(*) AS n FROM m_box");
                ctx.outbox().waiting();
            }
            return new SelfCheckResult(true, "ok");
        } catch (RuntimeException e) {
            return new SelfCheckResult(false, e.toString());
        }
    }

    @Override
    public void stop() {
        views = null;
    }
}
