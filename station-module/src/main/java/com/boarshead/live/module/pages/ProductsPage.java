package com.boarshead.live.module.pages;

import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.Routes;
import com.boarshead.live.module.Catalog;
import com.boarshead.live.module.Features;
import com.boarshead.live.module.Views;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.boarshead.live.api.SyncedData.sqlName;

public final class ProductsPage {

    private static final List<String> ALLERGEN_TABLES = List.of("products", "allergens", "product_allergens");
    private static final String ALLERGENS_BY_PRODUCT = """
            SELECT p.key AS epn, group_concat(json_extract(a.json, '$.name'), ', ') AS names
            FROM %s p
            JOIN %s pa ON json_extract(pa.json, '$.epn') = p.key
            JOIN %s a ON a.key = json_extract(pa.json, '$.allergen')
            GROUP BY p.key""".formatted(sqlName("products"), sqlName("product_allergens"), sqlName("allergens"));

    private final ModuleContext ctx;
    private final Views views;
    private final Catalog.Reader catalog;
    private final Features features;

    public ProductsPage(ModuleContext ctx, Views views, Catalog.Reader catalog, Features features) {
        this.ctx = ctx;
        this.views = views;
        this.catalog = catalog;
        this.features = features;
    }

    public void register(Routes routes) {
        routes.get("/products", r -> {
            Map<String, Object> model = new HashMap<>();
            model.put("products", catalog.read(ctx.data()).products());
            if (features.allergens()) {
                model.put("allergensSynced", ctx.data().tables().containsAll(ALLERGEN_TABLES));
                model.put("allergens", allergensByProduct());
            }
            return Response.html(views.page("products", model));
        });
    }

    private Map<String, String> allergensByProduct() {
        Map<String, String> out = new HashMap<>();
        if (!ctx.data().tables().containsAll(ALLERGEN_TABLES)) {
            return out;
        }
        for (Map<String, Object> row : ctx.db().query(ALLERGENS_BY_PRODUCT)) {
            out.put(String.valueOf(row.get("epn")), String.valueOf(row.get("names")));
        }
        return out;
    }
}
