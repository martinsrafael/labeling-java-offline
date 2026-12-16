package com.boarshead.live.server.admin;

import com.boarshead.live.server.releases.ReleaseCatalog;
import com.boarshead.live.server.releases.ReleaseInfo;
import com.boarshead.live.server.releases.StationStatusStore;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;

@Controller
@RequestMapping("/admin/releases")
public class ReleasesController {

    private final ReleaseCatalog releases;
    private final StationStatusStore stations;

    public ReleasesController(ReleaseCatalog releases, StationStatusStore stations) {
        this.releases = releases;
        this.stations = stations;
    }

    @GetMapping
    public String page(Model model) {
        model.addAttribute("releases", releases.available());
        model.addAttribute("published", releases.published().orElse(null));
        model.addAttribute("skipped", releases.skipped());
        model.addAttribute("releasesDir", releases.dir().toString());
        model.addAttribute("stations", stations.all());
        return "releases";
    }

    @PostMapping("/{version}/publish")
    public String publish(@PathVariable String version) {
        try {
            releases.publish(version);
        } catch (NoSuchElementException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
        return "redirect:/admin/releases";
    }

    @PostMapping("/{version}/rollback")
    public String rollBack(@PathVariable String version) {
        try {
            releases.rollBackTo(version);
        } catch (NoSuchElementException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        return "redirect:/admin/releases";
    }

    @PostMapping("/upload")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> upload(@RequestBody byte[] body, HttpServletRequest request) {
        Map<String, String> query = new LinkedHashMap<>();
        if (request.getQueryString() != null) {
            for (String pair : request.getQueryString().split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            }
        }
        boolean publish = Boolean.parseBoolean(query.get("publish"));
        try {
            ReleaseInfo info = releases.upload(query.get("name"), body, Boolean.parseBoolean(query.get("replace")), publish);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", info.version());
            out.put("releaseSeq", info.releaseSeq());
            out.put("published", publish);
            return ResponseEntity.ok(out);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }
}
