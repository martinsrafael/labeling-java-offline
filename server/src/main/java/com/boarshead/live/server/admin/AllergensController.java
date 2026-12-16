package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.Allergen;
import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.data.ProductAllergen;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/admin/allergens")
public class AllergensController {

    private static final Pattern CODE = Pattern.compile("^[A-Z0-9_]{1,32}$");
    private static final String LIST = "redirect:/admin/allergens";

    private final CatalogRepository repo;

    public AllergensController(CatalogRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public String list(Model model) {
        return page(model, null);
    }

    @PostMapping
    public String save(@RequestParam String code, @RequestParam String name, Model model) {
        String c = code.strip().toUpperCase();
        String n = name.strip();
        if (!CODE.matcher(c).matches() || n.isEmpty() || n.length() > 60) {
            return page(model, "Code must be 1 to 32 letters, digits or underscores, and name 1 to 60 characters");
        }
        repo.saveAllergen(new Allergen(c, n));
        return LIST;
    }

    @PostMapping("/{code}/delete")
    public String delete(@PathVariable String code) {
        repo.deleteAllergen(code);
        return LIST;
    }

    @PostMapping("/products/{epn}")
    public String setProduct(@PathVariable String epn, @RequestParam(required = false) List<String> codes) {
        Set<String> known = repo.allergens().stream().map(Allergen::code).collect(Collectors.toSet());
        if (repo.product(epn).isPresent()) {
            repo.setProductAllergens(epn, codes == null ? List.of() : codes.stream().filter(known::contains).toList());
        }
        return LIST;
    }

    private String page(Model model, String error) {
        model.addAttribute("allergens", repo.allergens());
        model.addAttribute("products", repo.products());
        model.addAttribute("linked", repo.productAllergens().stream().map(ProductAllergen::id).collect(Collectors.toSet()));
        model.addAttribute("error", error);
        return "allergens";
    }
}
