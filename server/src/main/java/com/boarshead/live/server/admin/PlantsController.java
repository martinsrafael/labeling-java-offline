package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.CatalogRepository;
import com.boarshead.live.server.labels.Plant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class PlantsController {

    private final CatalogRepository repo;

    public PlantsController(CatalogRepository repo) {
        this.repo = repo;
    }

    @GetMapping("/plants")
    public List<Plant> plants() {
        return repo.plants();
    }
}
