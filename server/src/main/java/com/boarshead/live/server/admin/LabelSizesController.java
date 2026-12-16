package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.data.LabelSize;
import com.boarshead.live.server.labels.LabelSpec;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;

@Controller
@RequestMapping("/admin/label-sizes")
public class LabelSizesController {

    private static final String LIST = "redirect:/admin/label-sizes";

    private final CatalogRepository repo;

    public LabelSizesController(CatalogRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public String list(Model model) {
        return page(model, null);
    }

    @PostMapping
    public String add(@RequestParam String width, @RequestParam String height, Model model) {
        LabelSize size;
        try {
            size = LabelSize.of(new BigDecimal(width.strip()), new BigDecimal(height.strip()));
        } catch (NumberFormatException e) {
            return page(model, "Width and height must be numbers, such as 4 or 2.5");
        }
        if (LabelSpec.inches(size.name()) == null) {
            return page(model, "Width and height must be " + (int) LabelSpec.MIN_INCHES + " to "
                    + (int) LabelSpec.MAX_INCHES + " inches, with at most 2 decimals");
        }
        repo.saveLabelSize(size);
        return LIST;
    }

    @PostMapping("/delete")
    public String delete(@RequestParam String name, Model model) {
        long used = repo.labels().stream().filter(l -> name.equals(l.size())).count();
        if (used > 0) {
            return page(model, name + " is used by " + used + (used == 1 ? " label" : " labels")
                    + ". Change those labels to another size first.");
        }
        repo.deleteLabelSize(name);
        return LIST;
    }

    private String page(Model model, String error) {
        model.addAttribute("sizes", repo.labelSizes());
        model.addAttribute("error", error);
        return "label-sizes";
    }
}
