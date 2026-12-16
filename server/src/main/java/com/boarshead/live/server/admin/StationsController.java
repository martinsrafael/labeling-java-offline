package com.boarshead.live.server.admin;

import com.boarshead.live.server.data.StationRecords;
import com.boarshead.live.server.releases.StationStatusStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Controller
public class StationsController {

    public static final String PALLET = "pallet";

    public record Box(String serial, String netLb, String label, String printedAt) {
    }

    public record Pallet(String sscc, String up, String station, String epn, String description, String lot,
                         int boxCount, String netLb, String closedAt, String receivedAt, List<Box> boxes) {
    }

    private final StationStatusStore stations;
    private final StationRecords records;
    private final ObjectMapper mapper = new ObjectMapper();

    public StationsController(StationStatusStore stations, StationRecords records) {
        this.stations = stations;
        this.records = records;
    }

    @GetMapping("/admin/workstations")
    public String workstations(Model model) {
        model.addAttribute("stations", stations.all());
        return "workstations";
    }

    @GetMapping("/admin/transactions")
    public String transactions(Model model) {
        model.addAttribute("pallets", records.list(PALLET).stream().map(this::pallet).toList());
        return "transactions";
    }

    @GetMapping("/admin/transactions/{sscc}")
    public String transaction(@PathVariable String sscc, Model model) {
        model.addAttribute("p", records.find(PALLET, sscc).map(this::pallet)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        return "transaction";
    }

    private Pallet pallet(StationRecords.Stored r) {
        JsonNode j;
        try {
            j = mapper.readTree(r.json());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("bad stored pallet " + r.id(), e);
        }
        List<Box> boxes = new ArrayList<>();
        for (JsonNode b : j.path("boxes")) {
            boxes.add(new Box(b.path("serial").asText(), b.path("netLb").asText(), b.path("label").asText(),
                    b.path("printedAt").asText()));
        }
        return new Pallet(r.id(), r.up(), r.station(), j.path("epn").asText(), j.path("description").asText(),
                j.path("lot").asText(), boxes.size(), j.path("netLb").asText(), j.path("closedAt").asText(),
                r.receivedAt(), boxes);
    }
}
