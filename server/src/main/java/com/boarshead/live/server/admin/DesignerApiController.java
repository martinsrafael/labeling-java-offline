package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.AlreadyExistsException;
import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.data.LabelSize;
import com.boarshead.live.server.labels.Label;
import com.boarshead.live.server.labels.LabelData;
import com.boarshead.live.server.labels.LabelDataFactory;
import com.boarshead.live.server.labels.LabelSpec;
import com.boarshead.live.server.labels.Plant;
import com.boarshead.live.server.labels.PreviewRequest;
import com.boarshead.live.server.labels.Product;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
public class DesignerApiController {

    private final CatalogRepository repo;

    public DesignerApiController(CatalogRepository repo) {
        this.repo = repo;
    }

    @GetMapping("/products")
    public List<Product> products() {
        return repo.products();
    }

    @GetMapping("/label-sizes")
    public List<String> labelSizes() {
        return repo.labelSizes().stream().map(LabelSize::name).toList();
    }

    @GetMapping("/labels")
    public List<Label> labels() {
        return repo.labels();
    }

    @GetMapping("/labels/{id}")
    public ResponseEntity<?> label(@PathVariable String id) {
        return repo.label(id).<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> notFound(id));
    }

    @PutMapping("/labels/{id}")
    public ResponseEntity<?> save(@PathVariable String id, @RequestBody Label label,
                                  @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        if (label == null || !id.equals(label.id())) {
            throw new IllegalArgumentException("label id must match the path id");
        }
        LabelSpec.validate(label, false);
        if ("*".equals(ifNoneMatch)) {
            try {
                repo.createLabel(label);
            } catch (AlreadyExistsException e) {
                return error(HttpStatus.CONFLICT, "label " + id + " already exists");
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(label);
        }
        repo.saveLabel(label);
        return ResponseEntity.ok(label);
    }

    @DeleteMapping("/labels/{id}")
    public ResponseEntity<?> delete(@PathVariable String id) {
        if (repo.label(id).isEmpty()) {
            return notFound(id);
        }
        repo.deleteLabel(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/labels/preview")
    public ResponseEntity<?> preview(@RequestBody PreviewRequest request) {
        if (request.label() == null || isBlank(request.epn()) || isBlank(request.upCode())) {
            throw new IllegalArgumentException("label, epn and upCode are required");
        }
        Label label = request.label();
        LabelSpec.validate(label, true);
        Product product = repo.product(request.epn()).orElse(null);
        if (product == null) {
            return error(HttpStatus.NOT_FOUND, "unknown product: " + request.epn());
        }
        Plant plant = repo.plant(request.upCode()).orElse(null);
        if (plant == null) {
            return error(HttpStatus.NOT_FOUND, "unknown UP: " + request.upCode());
        }
        Product atUp = repo.productAt(product.epn(), plant.code()).orElse(null);
        String serial = isBlank(request.serial()) ? "0001" : request.serial().strip();
        LabelData data = LabelDataFactory.build(label, atUp != null ? atUp : product, plant,
                new LabelDataFactory.Inputs(request.netWeightLb(), request.lot(), serial, request.custom()),
                LocalDate.now());
        List<String> warnings = new ArrayList<>(data.warnings());
        if (atUp == null) {
            warnings.add(plant.name() + " does not pack this product, so its stations never print it.");
        }
        return ResponseEntity.ok(Map.of("values", data.values(), "warnings", warnings));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> badRequest(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, String.valueOf(e.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> unreadable(HttpMessageNotReadableException e) {
        return error(HttpStatus.BAD_REQUEST, "invalid JSON body");
    }

    private static ResponseEntity<?> notFound(String id) {
        return error(HttpStatus.NOT_FOUND, "label not found: " + id);
    }

    private static ResponseEntity<?> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
