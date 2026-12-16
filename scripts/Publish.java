import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Publish {

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("Usage: java scripts/Publish.java <zip> <server-url> <release-name>");
            System.exit(2);
        }
        Path zip = Path.of(args[0]);
        String server = args[1].replaceAll("/+$", "");
        String name = args[2];
        URI uri = URI.create(server + "/admin/releases/upload?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8)
                + "&publish=true&replace=true");
        HttpResponse<String> response;
        try {
            response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri)
                    .header("Content-Type", "application/zip")
                    .POST(HttpRequest.BodyPublishers.ofFile(zip)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            fail("cannot reach " + server + " (" + e + ")");
            return;
        }
        if (response.statusCode() != 200) {
            fail("server " + server + " refused release " + name + ": HTTP " + response.statusCode() + " " + response.body());
            return;
        }
        Matcher seq = Pattern.compile("\"releaseSeq\":(\\d+)").matcher(response.body());
        System.out.println("Published release " + name + " (sequence " + (seq.find() ? seq.group(1) : "?") + ") to " + server);
    }

    private static void fail(String message) {
        System.err.println("PUBLISH FAILED: " + message);
        System.exit(1);
    }
}
