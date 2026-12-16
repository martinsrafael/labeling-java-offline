package com.boarshead.live.server.releases;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class StationStatusStore {

    public record Status(String stationId, String up, String moduleVersion, String lastResult, int waitingToUpload,
                         Instant lastSeen) {
    }

    private final Map<String, Status> stations = new ConcurrentHashMap<>();

    public void record(String stationId, String up, String moduleVersion, String lastResult, int waitingToUpload) {
        stations.put(stationId, new Status(stationId, up, moduleVersion, lastResult, waitingToUpload, Instant.now()));
    }

    public List<Status> all() {
        return stations.values().stream().sorted(Comparator.comparing(Status::stationId)).toList();
    }
}
