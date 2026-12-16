package com.boarshead.live.kernel.host;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class KernelLog {

    private static final long MAX_BYTES = 4L << 20;
    private static volatile Path current;

    private KernelLog() {
    }

    public static void install(Path stateDir) {
        try {
            Files.createDirectories(stateDir);
            Path file = stateDir.resolve("kernel.log");
            PrintStream out = new PrintStream(new Tee(System.out, file), true, StandardCharsets.UTF_8);
            PrintStream err = new PrintStream(new Tee(System.err, file), true, StandardCharsets.UTF_8);
            System.setOut(out);
            System.setErr(err);
            current = file;
        } catch (IOException e) {
            System.err.println("cannot write kernel.log: " + e);
        }
    }

    public static String tail(int lines) {
        Path file = current;
        if (file == null || !Files.exists(file)) {
            return "";
        }
        try {
            List<String> all = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().toList();
            return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
        } catch (IOException e) {
            return "cannot read kernel.log: " + e;
        }
    }

    private static final class Tee extends OutputStream {
        private static final Object LOCK = new Object();
        private final OutputStream console;
        private final Path file;

        Tee(OutputStream console, Path file) {
            this.console = console;
            this.file = file;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            try {
                console.write(b, off, len);
            } catch (IOException | RuntimeException ignored) {
                // javaw has no usable console
            }
            synchronized (LOCK) {
                if (Files.exists(file) && Files.size(file) > MAX_BYTES) {
                    Files.move(file, file.resolveSibling("kernel.log.1"), StandardCopyOption.REPLACE_EXISTING);
                }
                Files.write(file, java.util.Arrays.copyOfRange(b, off, off + len),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        }

        @Override
        public void flush() {
            try {
                console.flush();
            } catch (IOException | RuntimeException ignored) {
                // see write
            }
        }
    }
}
