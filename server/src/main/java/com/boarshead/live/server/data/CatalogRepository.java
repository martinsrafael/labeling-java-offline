package com.boarshead.live.server.data;

import com.boarshead.live.server.labels.Label;
import com.boarshead.live.server.labels.Plant;
import com.boarshead.live.server.labels.Product;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class CatalogRepository {

    private final Db db;
    private final ObjectMapper mapper = new ObjectMapper();

    public CatalogRepository(Db db) {
        this.db = db;
    }

    public List<Product> products() {
        return all("products", "epn", Product.class);
    }

    public Optional<Product> product(String epn) {
        return one("products", "epn", epn, Product.class);
    }

    // The product as stations at that UP get it, with the UP's overrides; empty when the UP does not pack it.
    public Optional<Product> productAt(String epn, String up) {
        Optional<ProductUp> packed = productUps().stream()
                .filter(r -> r.epn().equals(epn) && r.up().equals(up)).findFirst();
        return packed.flatMap(row -> product(epn).map(p -> {
            try {
                return parse(withOverrides(mapper.writeValueAsString(p), row.overrides()), Product.class);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("bad stored product", e);
            }
        }));
    }

    public void createProduct(Product product) {
        insert("products", "epn", product.epn(), product);
    }

    public void createLabel(Label label) {
        insert("labels", "id", label.id(), label);
    }

    public void saveProduct(Product product) {
        upsert("products", "epn", product.epn(), product);
    }

    public void deleteProduct(String epn) {
        db.write(c -> {
            for (ProductUp row : productUps(c)) {
                if (row.epn().equals(epn)) {
                    delete(c, "product_ups", "id", row.id());
                }
            }
            for (ProductAllergen link : links(c)) {
                if (link.epn().equals(epn)) {
                    delete(c, "product_allergens", "id", link.id());
                }
            }
            delete(c, "products", "epn", epn);
            DataVersion.bump(c);
            return null;
        });
    }

    public List<ProductUp> productUps() {
        return db.read(this::productUps);
    }

    public void setProductUps(String epn, List<ProductUp> rows) {
        db.write(c -> {
            for (ProductUp row : productUps(c)) {
                if (row.epn().equals(epn)) {
                    delete(c, "product_ups", "id", row.id());
                }
            }
            for (ProductUp row : rows) {
                put(c, "product_ups", "id", row.id(), row);
            }
            DataVersion.bump(c);
            return null;
        });
    }

    public void seedProductUps(List<ProductUp> rows) {
        db.write(c -> {
            for (ProductUp row : rows) {
                put(c, "product_ups", "id", row.id(), row);
            }
            DataVersion.bump(c);
            return null;
        });
    }

    private List<ProductUp> productUps(Connection c) throws SQLException {
        return rows(c, "product_ups", "id").stream().map(json -> parse(json, ProductUp.class)).toList();
    }

    public List<Label> labels() {
        return all("labels", "id", Label.class).stream()
                .sorted(Comparator.comparing(Label::type).thenComparing(Label::id)).toList();
    }

    public Optional<Label> label(String id) {
        return one("labels", "id", id, Label.class);
    }

    public void saveLabel(Label label) {
        upsert("labels", "id", label.id(), label);
    }

    public void deleteLabel(String id) {
        remove("labels", "id", id);
    }

    public List<LabelSize> labelSizes() {
        return all("label_sizes", "id", LabelSize.class).stream()
                .sorted(Comparator.comparing(LabelSize::width).thenComparing(LabelSize::height)).toList();
    }

    // label_sizes is not synced, so it leaves the data version alone.
    public void saveLabelSize(LabelSize size) {
        db.write(c -> {
            put(c, "label_sizes", "id", size.name(), size);
            return null;
        });
    }

    public void deleteLabelSize(String name) {
        db.write(c -> {
            delete(c, "label_sizes", "id", name);
            return null;
        });
    }

    public List<Plant> plants() {
        return all("plants", "code", Plant.class);
    }

    public Optional<Plant> plant(String code) {
        return one("plants", "code", code, Plant.class);
    }

    public void seed(List<Product> products, List<Label> labels, List<Plant> plants) {
        db.write(c -> {
            for (Product p : products) {
                put(c, "products", "epn", p.epn(), p);
            }
            for (Label l : labels) {
                put(c, "labels", "id", l.id(), l);
            }
            for (Plant p : plants) {
                put(c, "plants", "code", p.code(), p);
            }
            DataVersion.bump(c);
            return null;
        });
    }

    public List<Allergen> allergens() {
        return all("allergens", "code", Allergen.class);
    }

    public void saveAllergen(Allergen allergen) {
        upsert("allergens", "code", allergen.code(), allergen);
    }

    public void deleteAllergen(String code) {
        db.write(c -> {
            for (ProductAllergen link : links(c)) {
                if (link.allergen().equals(code)) {
                    delete(c, "product_allergens", "id", link.id());
                }
            }
            delete(c, "allergens", "code", code);
            DataVersion.bump(c);
            return null;
        });
    }

    public List<ProductAllergen> productAllergens() {
        return db.read(this::links);
    }

    public void setProductAllergens(String epn, List<String> codes) {
        db.write(c -> {
            for (ProductAllergen link : links(c)) {
                if (link.epn().equals(epn)) {
                    delete(c, "product_allergens", "id", link.id());
                }
            }
            for (String code : codes) {
                ProductAllergen link = ProductAllergen.of(epn, code);
                put(c, "product_allergens", "id", link.id(), link);
            }
            DataVersion.bump(c);
            return null;
        });
    }

    public void seedAllergens(List<Allergen> allergens, List<ProductAllergen> links) {
        db.write(c -> {
            for (Allergen a : allergens) {
                put(c, "allergens", "code", a.code(), a);
            }
            for (ProductAllergen l : links) {
                put(c, "product_allergens", "id", l.id(), l);
            }
            DataVersion.bump(c);
            return null;
        });
    }

    private List<ProductAllergen> links(Connection c) throws SQLException {
        return rows(c, "product_allergens", "id").stream().map(json -> parse(json, ProductAllergen.class)).toList();
    }

    public long dataVersion() {
        return db.read(DataVersion::current);
    }

    public String snapshotVersion(String up) {
        return dataVersion() + "-" + up;
    }

    public String snapshotJson(String up) {
        return db.read(c -> {
            Map<String, ProductUp> packedHere = new HashMap<>();
            for (ProductUp row : productUps(c)) {
                if (row.up().equals(up)) {
                    packedHere.put(row.epn(), row);
                }
            }
            StringBuilder out = new StringBuilder("{\"version\":" + quote(DataVersion.current(c) + "-" + up)
                    + ",\"tables\":[");
            for (SyncedTables.Table t : SyncedTables.ALL) {
                if (out.charAt(out.length() - 1) != '[') {
                    out.append(',');
                }
                out.append("{\"name\":\"").append(t.name()).append("\",\"rows\":[");
                boolean first = true;
                for (String[] row : keyedRows(c, t.name(), t.keyColumn())) {
                    String json = forUp(t.name(), row[0], row[1], up, packedHere);
                    if (json != null) {
                        out.append(first ? "" : ",").append("{\"key\":").append(quote(row[0]))
                                .append(",\"json\":").append(json).append('}');
                        first = false;
                    }
                }
                out.append("]}");
            }
            return out.append("]}").toString();
        });
    }

    private String forUp(String table, String key, String json, String up, Map<String, ProductUp> packedHere) {
        return switch (table) {
            case "products" -> packedHere.containsKey(key) ? withOverrides(json, packedHere.get(key).overrides()) : null;
            case "labels" -> parse(json, Label.class).plants().includes(up) ? json : null;
            case "plants" -> key.equals(up) ? json : null;
            case "product_allergens" -> packedHere.containsKey(parse(json, ProductAllergen.class).epn()) ? json : null;
            default -> json;
        };
    }

    private String withOverrides(String productJson, Map<String, String> overrides) {
        if (overrides.isEmpty()) {
            return productJson;
        }
        try {
            ObjectNode product = (ObjectNode) mapper.readTree(productJson);
            for (Map.Entry<String, String> o : overrides.entrySet()) {
                if (ProductUp.WHOLE_NUMBERS.contains(o.getKey())) {
                    product.put(o.getKey(), Integer.parseInt(o.getValue()));
                } else if (ProductUp.OVERRIDABLE.contains(o.getKey())) {
                    product.put(o.getKey(), new BigDecimal(o.getValue()));
                }
            }
            return mapper.writeValueAsString(product);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("bad stored product", e);
        }
    }

    private List<String[]> keyedRows(Connection c, String table, String key) throws SQLException {
        List<String[]> out = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT " + key + ", json FROM " + table + " ORDER BY " + key);
             ResultSet rs = s.executeQuery()) {
            while (rs.next()) {
                out.add(new String[]{rs.getString(1), rs.getString(2)});
            }
        }
        return out;
    }

    private String quote(String value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> List<T> all(String table, String key, Class<T> type) {
        return db.read(c -> rows(c, table, key).stream().map(json -> parse(json, type)).toList());
    }

    private List<String> rows(Connection c, String table, String key) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT json FROM " + table + " ORDER BY " + key);
             ResultSet rs = s.executeQuery()) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private <T> Optional<T> one(String table, String key, String id, Class<T> type) {
        return db.read(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT json FROM " + table + " WHERE " + key + "=?")) {
                s.setString(1, id);
                try (ResultSet rs = s.executeQuery()) {
                    return rs.next() ? Optional.of(parse(rs.getString(1), type)) : Optional.<T>empty();
                }
            }
        });
    }

    private void upsert(String table, String key, String id, Object value) {
        db.write(c -> {
            put(c, table, key, id, value);
            DataVersion.bump(c);
            return null;
        });
    }

    private void insert(String table, String key, String id, Object value) {
        db.write(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO " + table + "(" + key + ", json) VALUES(?, ?)")) {
                s.setString(1, id);
                s.setString(2, mapper.writeValueAsString(value));
                s.executeUpdate();
            } catch (SQLException e) {
                if (e instanceof SQLIntegrityConstraintViolationException) {
                    throw new AlreadyExistsException(id);
                }
                throw e;
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
            DataVersion.bump(c);
            return null;
        });
    }

    private void remove(String table, String key, String id) {
        db.write(c -> {
            delete(c, table, key, id);
            DataVersion.bump(c);
            return null;
        });
    }

    private void delete(Connection c, String table, String key, String id) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("DELETE FROM " + table + " WHERE " + key + "=?")) {
            s.setString(1, id);
            s.executeUpdate();
        }
    }

    private void put(Connection c, String table, String key, String id, Object value) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "MERGE INTO " + table + "(" + key + ", json) KEY(" + key + ") VALUES(?, ?)")) {
            s.setString(1, id);
            s.setString(2, mapper.writeValueAsString(value));
            s.executeUpdate();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T parse(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("bad stored " + type.getSimpleName(), e);
        }
    }
}
