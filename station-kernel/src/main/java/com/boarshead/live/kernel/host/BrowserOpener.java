package com.boarshead.live.kernel.host;

import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

public final class BrowserOpener {

    private static final List<String> MODERN_BROWSERS = List.of(
            "Microsoft\\Edge\\Application\\msedge.exe",
            "Google\\Chrome\\Application\\chrome.exe");

    private BrowserOpener() {
    }

    public static void openUnlessDisabled(String url, String[] args) {
        if (Arrays.asList(args).contains("--no-browser") || Arrays.asList(args).contains("--dev")) {
            return;
        }
        Thread.ofPlatform().name("open-browser").daemon().start(() -> open(url));
    }

    static void open(String url) {
        try {
            if (Autostart.windows()) {
                // the default browser on a station can be Internet Explorer, which cannot run the pages
                Optional<Path> browser = modernBrowser();
                if (browser.isPresent()) {
                    new ProcessBuilder(browser.get().toString(), url).start();
                    return;
                }
                System.out.println("Edge and Chrome not found; opening the default browser. Internet Explorer cannot show the station pages.");
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return;
            }
            if (Autostart.windows()) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
                return;
            }
            System.out.println("no way to open a browser here; open " + url);
        } catch (Exception | LinkageError e) {
            System.out.println("could not open the browser: " + e);
        }
    }

    static Optional<Path> modernBrowser() {
        return Stream.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")
                .map(System::getenv)
                .filter(Objects::nonNull)
                .flatMap(root -> MODERN_BROWSERS.stream().map(exe -> Path.of(root, exe)))
                .filter(Files::isRegularFile)
                .findFirst();
    }
}
