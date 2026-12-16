package com.boarshead.live.kernel.web;

import com.boarshead.live.kernel.sync.SyncClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@FunctionalInterface
public interface ManifestProbe {

    record Up(String code, String name) {
    }

    String check(String serverUrl, String stationId);

    default List<Up> ups(String serverUrl, String stationId) throws IOException {
        return List.of();
    }

    static ManifestProbe http() {
        return new Http();
    }

    final class Http implements ManifestProbe {

        private static final ObjectMapper JSON = new ObjectMapper();
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

        @Override
        public String check(String url, String stationId) {
            try {
                int status = get(url, stationId).statusCode();
                if (status == 401 || status == 403) {
                    return "Reached the server, but it refused the station credentials (HTTP " + status + ")";
                }
                return status == 200 ? null : "Server answered HTTP " + status;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "Interrupted";
            } catch (Exception e) {
                return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            }
        }

        @Override
        public List<Up> ups(String url, String stationId) throws IOException {
            try {
                HttpResponse<String> r = get(url, stationId);
                if (r.statusCode() != 200) {
                    throw new IOException("server answered HTTP " + r.statusCode());
                }
                List<Up> out = new ArrayList<>();
                for (JsonNode up : JSON.readTree(r.body())) {
                    out.add(new Up(up.path("code").asText(), up.path("name").asText()));
                }
                return out;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            } catch (IllegalArgumentException e) {
                throw new IOException("the server URL is not valid");
            }
        }

        // the UP list needs the station credentials and no UP, so it works before Setup is complete
        private HttpResponse<String> get(String url, String stationId) throws IOException, InterruptedException {
            String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/sync/ups"))
                    .timeout(Duration.ofSeconds(5))
                    .header("X-Client-Id", stationId)
                    .header("X-Client-Secret", SyncClient.CLIENT_SECRET)
                    .GET().build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
