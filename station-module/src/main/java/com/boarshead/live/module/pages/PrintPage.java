package com.boarshead.live.module.pages;

import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.Routes;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.module.Catalog;
import com.boarshead.live.module.Features;
import com.boarshead.live.module.Views;
import com.boarshead.live.module.print.Label;
import com.boarshead.live.module.print.LabelData;
import com.boarshead.live.module.print.LabelDataFactory;
import com.boarshead.live.module.print.LabelRenderer;
import com.boarshead.live.module.print.LabelSpec;
import com.boarshead.live.module.print.Plant;
import com.boarshead.live.module.print.Product;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PrintPage {

    static final String FAILED = "Print didn't go through, press Print again";
    static final String PRODUCT_GONE = "That product is no longer available";
    static final String LABEL_GONE = "That label is no longer available";
    static final String NO_UP = "This station has not received its UP yet. Check the UP on the Setup page.";
    static final String PALLET_KIND = "pallet";
    private static final DateTimeFormatter YYMMDD = DateTimeFormatter.ofPattern("yyMMdd");

    private final ModuleContext ctx;
    private final Views views;
    private final Catalog.Reader catalog;
    private final Features features;
    private final Clock clock;
    private final PalletStore pallets;
    private final ObjectMapper json = new ObjectMapper();

    public PrintPage(ModuleContext ctx, Views views, Catalog.Reader catalog, Features features, Clock clock) {
        this.ctx = ctx;
        this.views = views;
        this.catalog = catalog;
        this.features = features;
        this.clock = clock;
        this.pallets = new PalletStore(ctx.db());
    }

    public void register(Routes routes) {
        routes.get("/", this::show);
        routes.post("/print", this::print);
        routes.get("/fragments/labels", this::labelOptions);
        if (features.pallets()) {
            routes.post("/pallet/close", this::closePallet);
        }
        routes.get("/fragments/weight", r -> Response.html(views.fragment("print", "weight", weightModel())));
        routes.get("/fragments/preview", this::preview);
        routes.get("/fragments/fields", this::fields);
    }

    private Response show(Request req) {
        Catalog data = catalog.read(ctx.data());
        Selection start = new Selection("", "", today().format(YYMMDD));
        if (features.pallets()) {
            Optional<PalletStore.Pallet> open = pallets.open();
            if (open.isPresent()) {
                String epn = open.get().epn();
                String label = data.labelsFor(epn, false).stream().findFirst().map(Label::id).orElse("");
                start = new Selection(epn, label, open.get().lot());
            }
        }
        return page(data, start, null, false);
    }

    private record Selection(String product, String label, String lot, Map<String, String> custom) {
        Selection(String product, String label, String lot) {
            this(product, label, lot, Map.of());
        }

        Selection withProduct(String p) {
            return new Selection(p, label, lot, custom);
        }

        Selection withLabel(String l) {
            return new Selection(product, l, lot, custom);
        }
    }

    private Response print(Request req) {
        Map<String, String> form = req.form();
        Catalog data = catalog.read(ctx.data());
        Selection chosen = new Selection(Params.get(form, "product"), Params.get(form, "label"),
                Params.get(form, "lot"), Params.custom(form));
        Optional<Plant> plant = data.up();
        if (plant.isEmpty()) {
            return page(data, chosen, NO_UP, true);
        }
        Optional<Product> product = data.product(chosen.product());
        if (product.isEmpty()) {
            String message = chosen.product().isEmpty() ? "Choose a product." : PRODUCT_GONE;
            return page(data, chosen.withProduct(""), message, true);
        }
        Optional<Label> label = data.label(chosen.label());
        if (label.isEmpty()) {
            String message = chosen.label().isEmpty() ? "Choose a label." : LABEL_GONE;
            return page(data, chosen.withLabel(""), message, true);
        }
        if (label.get().pallet()) {
            return page(data, chosen.withLabel(""), features.pallets()
                    ? "Choose a box label. The pallet label prints from the pallet panel."
                    : "Choose a box label. This station does not print pallet labels.", true);
        }
        if (LabelSpec.inches(label.get().size()) == null) {
            return page(data, chosen, unreadableSize(label.get()), true);
        }
        Optional<BigDecimal> weight = netLb(ctx.hardware().scale());
        if (weight.isEmpty()) {
            return page(data, chosen, "Wait for a stable weight, then press Print.", true);
        }
        String net = weight.get().toPlainString();
        Map<String, String> custom = chosen.custom();
        LocalDate today = today();
        // resolved once, so the boxes and the pallet label carry the same lot even if the pallet closes another day
        String lot = chosen.lot().isBlank() ? LabelDataFactory.defaultLot(today) : chosen.lot().strip();
        try {
            LabelDataFactory.build(label.get(), product.get(), plant.get(),
                    new LabelDataFactory.Inputs(net, lot, "0", custom), today, true);
        } catch (IllegalArgumentException e) {
            return page(data, chosen, e.getMessage(), true);
        }
        Optional<PalletStore.Pallet> open = features.pallets() ? pallets.open() : Optional.empty();
        if (open.isPresent() && !(open.get().epn().equals(product.get().epn()) && open.get().lot().equals(lot))) {
            return page(data, chosen, "A pallet is open for " + open.get().epn() + " lot " + open.get().lot()
                    + ". Print its pallet label before starting another product or lot.", true);
        }
        if (features.pallets() && open.isEmpty() && !LabelDataFactory.validStationId(ctx.stationId())) {
            return page(data, chosen, "Pallets need a station id from 1 to 999. Set it on the Setup page.", true);
        }
        String serial = Long.toString(ctx.nextSerial());
        failIfFaulty();
        try {
            LabelData values = LabelDataFactory.build(label.get(), product.get(), plant.get(),
                    new LabelDataFactory.Inputs(net, lot, serial, custom), today, true);
            ctx.hardware().print(LabelRenderer.render(label.get(), values.values(), printerDpi()));
        } catch (Exception e) {
            ctx.reportPrintFailure(e.toString());
            return page(data, chosen, FAILED, true);
        }
        if (features.history()) {
            ctx.db().update("INSERT INTO m_print_history(at, epn, label_id, weight, serial) VALUES (?, ?, ?, ?, ?)",
                    now(), product.get().epn(), label.get().id(), net, serial);
        }
        if (open.isPresent()) {
            pallets.addBox(open.get().id(), serial, label.get().id(), net, now());
        } else if (features.pallets()) {
            pallets.startWithBox(LabelDataFactory.ssccFor(ctx.stationId(), ctx.nextSerial()), product.get().epn(),
                    product.get().description(), lot, serial, label.get().id(), net, now());
        }
        return page(data, chosen, "Printed box " + serial + ", " + net + " lb.", false);
    }

    private Response closePallet(Request req) {
        Catalog data = catalog.read(ctx.data());
        Optional<PalletStore.Pallet> open = pallets.open();
        Selection current = new Selection(open.map(PalletStore.Pallet::epn).orElse(""), "",
                open.map(PalletStore.Pallet::lot).orElse(""));
        if (open.isEmpty() || open.get().boxCount() == 0) {
            return page(data, current, "There is no pallet with boxes to close.", true);
        }
        PalletStore.Pallet pallet = open.get();
        Optional<Plant> plant = data.up();
        if (plant.isEmpty()) {
            return page(data, current, NO_UP, true);
        }
        Optional<Product> product = data.product(pallet.epn());
        if (product.isEmpty()) {
            return page(data, current, "Product " + pallet.epn() + " is no longer sent to this UP, so its pallet label cannot print.", true);
        }
        Optional<Label> label = data.labelsFor(pallet.epn(), true).stream().findFirst();
        if (label.isEmpty()) {
            return page(data, current, "No pallet label is assigned to product " + pallet.epn() + " at this UP.", true);
        }
        if (LabelSpec.inches(label.get().size()) == null) {
            return page(data, current, unreadableSize(label.get()), true);
        }
        failIfFaulty();
        try {
            LabelData values = LabelDataFactory.build(label.get(), product.get(), plant.get(),
                    new LabelDataFactory.Inputs("", pallet.lot(), "", Map.of()), today(), false,
                    new LabelDataFactory.PalletTotals(pallet.sscc(), pallet.boxCount(), pallet.net()));
            ctx.hardware().print(LabelRenderer.render(label.get(), values.values(), printerDpi()));
        } catch (Exception e) {
            ctx.reportPrintFailure(e.toString());
            return page(data, current, FAILED, true);
        }
        String closedAt = now();
        // queued before the pallet is marked closed: a crash in between resends the same SSCC, which the server keeps once
        ctx.outbox().add(PALLET_KIND, pallet.sscc(), palletJson(pallet, plant.get(), label.get(), closedAt));
        pallets.close(pallet.id(), closedAt);
        return page(data, new Selection("", "", today().format(YYMMDD)), "Pallet " + pallet.sscc() + " closed: "
                + pallet.boxCount() + " boxes, " + pallet.net().toPlainString() + " lb.", false);
    }

    private static String unreadableSize(Label label) {
        return "Label " + label.id() + " has a size this station cannot read (" + label.size()
                + "). Fix it in the label designer.";
    }

    private String palletJson(PalletStore.Pallet pallet, Plant up, Label label, String closedAt) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("sscc", pallet.sscc());
        out.put("up", up.code());
        out.put("epn", pallet.epn());
        out.put("description", pallet.description());
        out.put("lot", pallet.lot());
        out.put("palletLabel", label.id());
        out.put("netLb", pallet.net().toPlainString());
        out.put("openedAt", pallet.openedAt());
        out.put("closedAt", closedAt);
        out.put("boxes", pallet.boxes().stream().map(b -> Map.of("serial", b.serial(), "label", b.labelId(),
                "netLb", b.netLb(), "printedAt", b.printedAt())).toList());
        try {
            return json.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Response labelOptions(Request req) {
        Catalog data = catalog.read(ctx.data());
        String epn = Params.get(req.query(), "product");
        List<Label> labels = labelChoices(data, epn);
        return Response.html(views.fragment("print", "labels", Map.of("labels", labels,
                "selectedLabel", labels.stream().findFirst().map(Label::id).orElse(""), "productChosen", !epn.isEmpty())));
    }

    private List<Label> labelChoices(Catalog data, String epn) {
        if (epn.isEmpty()) {
            return List.of();
        }
        return data.labelsFor(epn, false);
    }

    private Response preview(Request req) {
        Map<String, String> q = req.query();
        Catalog data = catalog.read(ctx.data());
        String epn = Params.get(q, "product");
        String labelId = Params.get(q, "label");
        Map<String, Object> model = new HashMap<>();
        Optional<Product> product = data.product(epn);
        Optional<Label> label = data.label(labelId);
        if (!epn.isEmpty() && product.isEmpty()) {
            model.put("note", PRODUCT_GONE);
        } else if (!labelId.isEmpty() && label.isEmpty()) {
            model.put("note", LABEL_GONE);
        } else if (product.isEmpty() || label.isEmpty()) {
            model.put("note", "Choose a product and a label to see the preview.");
        } else {
            Plant plant = data.up().orElse(new Plant("", "No UP", ""));
            String net = netLb(ctx.hardware().scale()).map(BigDecimal::toPlainString).orElse("");
            try {
                LabelData values = LabelDataFactory.build(label.get(), product.get(), plant,
                        new LabelDataFactory.Inputs(net, Params.get(q, "lot"), "", Params.custom(q)), today(), false);
                model.put("preview", LabelPreview.of(label.get(), values.values()));
                model.put("warnings", values.warnings());
            } catch (IllegalArgumentException e) {
                model.put("note", e.getMessage());
            }
        }
        return Response.html(views.fragment("print", "preview", model));
    }

    private Response fields(Request req) {
        Optional<Label> label = catalog.read(ctx.data()).label(Params.get(req.query(), "label"));
        return Response.html(views.fragment("print", "fields",
                Map.of("customFields", label.map(Label::customFields).orElse(List.of()), "customValues", Map.of())));
    }

    private Response page(Catalog data, Selection s, String message, boolean problem) {
        Map<String, Object> model = new HashMap<>(weightModel());
        List<Label> labels = labelChoices(data, s.product());
        String label = !s.label().isEmpty() ? s.label() : labels.stream().findFirst().map(Label::id).orElse("");
        model.put("products", data.products());
        model.put("labels", labels);
        model.put("productChosen", !s.product().isEmpty());
        model.put("upName", data.up().map(Plant::name).orElse(null));
        model.put("selectedProduct", s.product());
        model.put("selectedLabel", label);
        model.put("palletsOn", features.pallets());
        if (features.pallets()) {
            model.put("openPallet", pallets.open().orElse(null));
            model.put("lastPallets", pallets.lastClosed(5));
            model.put("waitingToUpload", ctx.outbox().waiting());
        }
        model.put("lot", s.lot().isEmpty() ? today().format(YYMMDD) : s.lot());
        model.put("customFields", data.label(label).map(Label::customFields).orElse(List.of()));
        model.put("customValues", s.custom());
        model.put("message", message);
        model.put("problem", problem);
        return Response.html(views.page("print", model));
    }

    private Map<String, Object> weightModel() {
        ScaleReading r = ctx.hardware().scale();
        PrinterState printer = ctx.hardware().printer();
        Optional<BigDecimal> net = netLb(r);
        Map<String, Object> m = new HashMap<>();
        m.put("weightText", r == null || r.weight() == null || r.weight().isBlank()
                ? "—" : r.weight() + " " + (r.unit() == null ? "" : r.unit()));
        m.put("stable", r != null && r.stable());
        m.put("scaleStatus", r == null || r.status() == null ? "unknown" : r.status());
        m.put("printerStatus", printer == null || printer.status() == null ? "unknown" : printer.status());
        m.put("printable", net.isPresent());
        return m;
    }

    static Optional<BigDecimal> netLb(ScaleReading r) {
        if (r == null || !r.stable() || r.weight() == null || r.weight().isBlank()) {
            return Optional.empty();
        }
        BigDecimal w;
        try {
            w = new BigDecimal(r.weight().strip());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        w = w.setScale(2, RoundingMode.HALF_UP);
        return w.signum() > 0 ? Optional.of(w) : Optional.empty();
    }

    // Thrown outside the print try block so the kernel counts it as a module error, not a printer problem.
    private void failIfFaulty() {
        if (features.printFault()) {
            throw new IllegalStateException("print fault built into " + ctx.moduleVersion());
        }
    }

    private String now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    // A kernel older than this module has no printerDpi(); those stations all have 300 dpi printers.
    private int printerDpi() {
        try {
            return ctx.hardware().printerDpi();
        } catch (NoSuchMethodError e) {
            return LabelSpec.DEFAULT_DPI;
        }
    }
}
