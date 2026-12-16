package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.AlreadyExistsException;
import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.data.ProductUp;
import com.boarshead.live.server.labels.Plant;
import com.boarshead.live.server.labels.Product;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Controller
@RequestMapping("/admin/products")
public class ProductsController {

    private static final Pattern EPN = Pattern.compile("^[A-Za-z0-9._-]{1,32}$");
    private static final Pattern GTIN = Pattern.compile("^[0-9]{14}$");
    private static final int MAX = 100000;
    private static final String LIST = "redirect:/admin/products";

    private final CatalogRepository repo;

    public ProductsController(CatalogRepository repo) {
        this.repo = repo;
    }

    public record UpRow(String code, String name, boolean packed, Map<String, String> overrides) {
    }

    @GetMapping
    public String list(Model model) {
        Map<String, Long> upCount = new HashMap<>();
        Map<String, Long> customCount = new HashMap<>();
        for (ProductUp row : repo.productUps()) {
            upCount.merge(row.epn(), 1L, Long::sum);
            if (!row.overrides().isEmpty()) {
                customCount.merge(row.epn(), 1L, Long::sum);
            }
        }
        model.addAttribute("products", repo.products());
        model.addAttribute("upCount", upCount);
        model.addAttribute("customCount", customCount);
        model.addAttribute("upTotal", repo.plants().size());
        return "products";
    }

    @GetMapping("/new")
    public String newForm(Model model) {
        return form(model, true, new HashMap<>(Map.of("inventoryItemStatus", "Active", "primaryUom", "LB")),
                List.of(), upRows(null, null));
    }

    @PostMapping("/new")
    public String create(@RequestParam Map<String, String> params, Model model) {
        List<String> errors = new ArrayList<>();
        String epn = clean(params.get("epn"));
        if (epn.isEmpty()) {
            errors.add("EPN is required");
        } else if (!EPN.matcher(epn).matches()) {
            errors.add("EPN may only contain letters, digits, dot, dash and underscore");
        }
        return save(epn, params, errors, true, model);
    }

    @GetMapping("/{epn}/edit")
    public String editForm(@PathVariable String epn, Model model) {
        Product p = repo.product(epn).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Map<String, String> values = new HashMap<>();
        values.put("epn", p.epn());
        values.put("description", p.description());
        values.put("gtin", p.gtin());
        values.put("inventoryItemStatus", p.inventoryItemStatus());
        values.put("catchWeightFlag", String.valueOf(Boolean.TRUE.equals(p.catchWeightFlag())));
        values.put("primaryUom", p.primaryUom());
        values.put("shelfLifeDays", String.valueOf(p.shelfLifeDays()));
        values.put("caseToPiece", p.caseToPiece() == null ? null : p.caseToPiece().toString());
        values.put("casePerPallet", p.casePerPallet() == null ? null : p.casePerPallet().toString());
        values.put("boxTare", p.boxTare() == null ? null : p.boxTare().toPlainString());
        values.put("target", p.target() == null ? null : p.target().toPlainString());
        return form(model, false, values, List.of(), upRows(epn, null));
    }

    @PostMapping("/{epn}/edit")
    public String update(@PathVariable String epn, @RequestParam Map<String, String> params, Model model) {
        if (repo.product(epn).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return save(epn, params, new ArrayList<>(), false, model);
    }

    @PostMapping("/{epn}/delete")
    public String delete(@PathVariable String epn) {
        repo.deleteProduct(epn);
        return LIST;
    }

    private String save(String epn, Map<String, String> params, List<String> errors, boolean isNew, Model model) {
        String description = clean(params.get("description"));
        if (description.isEmpty()) {
            errors.add("Description is required");
        } else if (description.length() > 200) {
            errors.add("Description must be at most 200 characters");
        }
        String gtin = clean(params.get("gtin"));
        if (!gtin.isEmpty() && !GTIN.matcher(gtin).matches()) {
            errors.add("GTIN must be exactly 14 digits");
        }
        limit(params, "inventoryItemStatus", "Status", errors);
        limit(params, "primaryUom", "Unit", errors);
        Integer shelfLife = integer(params, "shelfLifeDays", "Shelf life (days)", true, errors);
        Integer caseToPiece = integer(params, "caseToPiece", "Pieces per case", false, errors);
        Integer casePerPallet = integer(params, "casePerPallet", "Cases per pallet", false, errors);
        BigDecimal tare = decimal(params, "boxTare", "Box tare", errors);
        BigDecimal target = decimal(params, "target", "Target weight", errors);
        List<ProductUp> ups = productUps(epn, params, errors);
        if (!errors.isEmpty()) {
            Map<String, String> values = new HashMap<>(params);
            values.put("epn", epn);
            return form(model, isNew, values, errors, upRows(epn, params));
        }
        Product product = new Product(epn, description, blankToNull(gtin),
                blankToNull(params.get("inventoryItemStatus")), "true".equals(params.get("catchWeightFlag")),
                blankToNull(params.get("primaryUom")), shelfLife, caseToPiece, casePerPallet, tare, target);
        if (isNew) {
            try {
                repo.createProduct(product);
            } catch (AlreadyExistsException e) {
                errors.add("A product with EPN " + epn + " already exists");
                Map<String, String> values = new HashMap<>(params);
                values.put("epn", epn);
                return form(model, true, values, errors, upRows(epn, params));
            }
        } else {
            repo.saveProduct(product);
        }
        repo.setProductUps(epn, ups);
        return LIST;
    }

    // Form fields: up.<CODE> ticks the UP, ov.<CODE>.<field> holds that UP's own value; blank means the master value.
    private List<ProductUp> productUps(String epn, Map<String, String> params, List<String> errors) {
        List<ProductUp> rows = new ArrayList<>();
        for (Plant plant : repo.plants()) {
            if (!params.containsKey("up." + plant.code())) {
                continue;
            }
            Map<String, String> overrides = new LinkedHashMap<>();
            for (String field : ProductUp.OVERRIDABLE) {
                String key = "ov." + plant.code() + "." + field;
                String raw = clean(params.get(key));
                if (raw.isEmpty() || raw.equals(clean(params.get(field)))) {
                    continue;
                }
                String name = plant.name() + " " + field;
                if (ProductUp.WHOLE_NUMBERS.contains(field)) {
                    Integer value = integer(params, key, name, false, errors);
                    overrides.put(field, String.valueOf(value));
                } else {
                    BigDecimal value = decimal(params, key, name, errors);
                    overrides.put(field, value == null ? raw : value.toPlainString());
                }
            }
            rows.add(ProductUp.of(epn, plant.code(), overrides));
        }
        return rows;
    }

    private List<UpRow> upRows(String epn, Map<String, String> submitted) {
        Map<String, ProductUp> saved = new HashMap<>();
        if (epn != null && submitted == null) {
            for (ProductUp row : repo.productUps()) {
                if (row.epn().equals(epn)) {
                    saved.put(row.up(), row);
                }
            }
        }
        List<UpRow> rows = new ArrayList<>();
        for (Plant plant : repo.plants()) {
            if (submitted == null) {
                ProductUp row = saved.get(plant.code());
                rows.add(new UpRow(plant.code(), plant.name(), row != null, row == null ? Map.of() : row.overrides()));
                continue;
            }
            Map<String, String> typed = new HashMap<>();
            for (String field : ProductUp.OVERRIDABLE) {
                typed.put(field, clean(submitted.get("ov." + plant.code() + "." + field)));
            }
            rows.add(new UpRow(plant.code(), plant.name(), submitted.containsKey("up." + plant.code()), typed));
        }
        return rows;
    }

    private String form(Model model, boolean isNew, Map<String, String> values, List<String> errors, List<UpRow> ups) {
        model.addAttribute("isNew", isNew);
        model.addAttribute("v", values);
        model.addAttribute("errors", errors);
        model.addAttribute("ups", ups);
        return "product-form";
    }

    private static void limit(Map<String, String> params, String key, String name, List<String> errors) {
        if (clean(params.get(key)).length() > 20) {
            errors.add(name + " must be at most 20 characters");
        }
    }

    private static Integer integer(Map<String, String> params, String key, String name, boolean required,
                                   List<String> errors) {
        String raw = clean(params.get(key));
        if (raw.isEmpty()) {
            if (required) {
                errors.add(name + " is required");
            }
            return required ? 0 : null;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value < 0 || value > MAX) {
                errors.add(name + " must be between 0 and 100000");
            }
            return value;
        } catch (NumberFormatException e) {
            errors.add(name + " must be a whole number");
            return required ? 0 : null;
        }
    }

    private static BigDecimal decimal(Map<String, String> params, String key, String name, List<String> errors) {
        String raw = clean(params.get(key));
        if (raw.isEmpty()) {
            return null;
        }
        try {
            BigDecimal value = new BigDecimal(raw);
            if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(MAX)) > 0) {
                errors.add(name + " must be between 0 and 100000");
            }
            return value;
        } catch (NumberFormatException e) {
            errors.add(name + " must be a number");
            return null;
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    private static String blankToNull(String value) {
        String cleaned = clean(value);
        return cleaned.isEmpty() ? null : cleaned;
    }
}
