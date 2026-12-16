package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.CatalogRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;

@Controller
@RequestMapping("/admin/labels")
public class LabelsController {

    private final CatalogRepository repo;

    public LabelsController(CatalogRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("labels", repo.labels());
        return "labels";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable String id) {
        repo.deleteLabel(id);
        return "redirect:/admin/labels";
    }

    @GetMapping("/designer")
    public String designer(@RequestParam(required = false) String id) {
        if (id != null && !id.isBlank()) {
            return "redirect:/admin/labels/designer#" + UriUtils.encodeFragment(id, StandardCharsets.UTF_8);
        }
        return "forward:/designer.html";
    }
}
