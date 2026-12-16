package com.boarshead.live.module;

import com.boarshead.live.api.Db;
import com.boarshead.live.api.Handler;
import com.boarshead.live.api.Hardware;
import com.boarshead.live.api.ModuleContext;
import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;
import com.boarshead.live.api.Routes;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.api.SyncedData;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class FakeContext implements ModuleContext {

    static final String PRODUCTS = """
            [{"epn":"52000","description":"OVENGOLD ROASTED TURKEY BREAST","gtin":"10042361000005",
              "inventoryItemStatus":"Active","catchWeightFlag":false,"primaryUom":"LB","shelfLifeDays":45,
              "caseToPiece":4,"casePerPallet":72,"boxTare":1.16963,"target":2.84},
             {"epn":"162760","description":"FRENCH ONION DIP 12OZ","gtin":"10042421162766","shelfLifeDays":21,
              "casePerPallet":96,"boxTare":2,"target":6.02}]""";
    static final String LABELS = """
            [{"id":"BX01","name":"Box label","type":"box","size":"4 × 3 in",
              "layout":[{"field":"Product name","x":5,"y":4,"size":"M","bold":true},
                        {"field":"Net weight","x":5,"y":22,"size":"L","bold":true},
                        {"field":"Lot","x":5,"y":53,"size":"S","bold":false},
                        {"field":"Box serial","x":5,"y":60,"size":"S","bold":false},
                        {"field":"custom:CF1","x":5,"y":68,"size":"S","bold":false},
                        {"field":"Barcode","x":8,"y":78,"w":84,"h":17,"size":"M","bold":false}],
              "customFields":[{"id":"CF1","name":"Line","maxLength":10,"defaultValue":"A"}],
              "products":"all","plants":"all"}]""";
    static final String PLANTS = """
            [{"code":"VILLARICA","name":"UP-Villa Rica","establishment":"Est. M31896VR/P-31896VR"}]""";

    final Map<String, Handler> gets = new TreeMap<>();
    final Map<String, Handler> posts = new TreeMap<>();
    final FakeDb db = new FakeDb();
    final FakeHardware hardware = new FakeHardware();
    final List<String> printFailures = new ArrayList<>();
    String products = PRODUCTS;
    String labels = LABELS;
    String plants = PLANTS;
    String stationId = "12";
    long serial;
    private final String version;

    FakeContext(String version) {
        this.version = version;
    }

    Response get(String path, Map<String, String> query) throws Exception {
        Handler h = gets.get(path);
        if (h == null) {
            throw new IllegalArgumentException("no GET " + path);
        }
        return h.handle(new Request("GET", path, query, Map.of(), Map.of()));
    }

    Response post(String path, Map<String, String> form) throws Exception {
        return posts.get(path).handle(new Request("POST", path, Map.of(), form, Map.of("hx-request", "true")));
    }

    static String body(Response r) {
        return new String(r.body(), StandardCharsets.UTF_8);
    }

    @Override
    public Routes routes() {
        return new Routes() {
            public void get(String path, Handler h) {
                gets.put(path, h);
            }

            public void post(String path, Handler h) {
                posts.put(path, h);
            }
        };
    }

    @Override
    public Db db() {
        return db;
    }

    @Override
    public SyncedData data() {
        return new SyncedData() {
            public java.util.List<String> tables() {
                return java.util.List.of("labels", "plants", "products");
            }

            public String rowsJson(String table) {
                return switch (table) {
                    case "products" -> products;
                    case "labels" -> labels;
                    case "plants" -> plants;
                    default -> "[]";
                };
            }

            public String dataVersion() {
                return "7";
            }
        };
    }

    @Override
    public Hardware hardware() {
        return hardware;
    }

    @Override
    public com.boarshead.live.api.Outbox outbox() {
        return new com.boarshead.live.api.Outbox() {
            @Override
            public void add(String kind, String id, String json) {
            }

            @Override
            public int waiting() {
                return 0;
            }
        };
    }

    @Override
    public String stationId() {
        return stationId;
    }

    @Override
    public long nextSerial() {
        return ++serial;
    }

    @Override
    public String moduleVersion() {
        return version;
    }

    @Override
    public void reportPrintFailure(String reason) {
        printFailures.add(reason);
    }

    record Update(String sql, List<Object> args) {
    }

    static final class FakeDb implements Db {
        final List<Update> updates = new ArrayList<>();
        final List<String> queries = new ArrayList<>();
        List<Map<String, Object>> rows = List.of();

        @Override
        public List<Map<String, Object>> query(String sql, Object... args) {
            queries.add(sql);
            return rows;
        }

        @Override
        public int update(String sql, Object... args) {
            updates.add(new Update(sql, List.of(args)));
            return 1;
        }
    }

    static final class FakeHardware implements Hardware {
        ScaleReading scale = new ScaleReading("12.34", "lb", true, "connected", Instant.now());
        IOException failWith;
        final List<String> printed = new ArrayList<>();

        @Override
        public ScaleReading scale() {
            return scale;
        }

        @Override
        public PrinterState printer() {
            return new PrinterState("ready", null);
        }

        @Override
        public void print(String zpl) throws IOException {
            if (failWith != null) {
                throw failWith;
            }
            printed.add(zpl);
        }
    }
}
