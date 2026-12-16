package com.boarshead.live.kernel.host;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

public final class Autostart {

    private static final String RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private static final String VALUE_NAME = "StationKernel";
    private static final MemorySegment HKEY_CURRENT_USER = MemorySegment.ofAddress(0xFFFFFFFF80000001L);
    private static final int KEY_QUERY_VALUE = 0x1;
    private static final int KEY_SET_VALUE = 0x2;
    private static final int REG_SZ = 1;
    private static final int ERROR_SUCCESS = 0;
    private static final int ERROR_FILE_NOT_FOUND = 2;

    public record State(boolean enabled, String command) {
    }

    private Autostart() {
    }

    // registry code has not run on a real station yet
    public static boolean offered() {
        return windows() && Boolean.getBoolean("station.autostart");
    }

    public static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    public static State state() {
        if (!windows()) {
            return new State(false, null);
        }
        try {
            String value = query();
            return new State(value != null, value);
        } catch (Throwable e) {
            return new State(false, "cannot read the registry: " + e);
        }
    }

    public static void set(boolean enabled) {
        if (!windows()) {
            return;
        }
        try {
            if (enabled) {
                write(command());
            } else {
                delete();
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    static String command() {
        Path javaw = Path.of(System.getProperty("java.home"), "bin", "javaw.exe").toAbsolutePath();
        return quote(javaw.toString())
                + " " + quote("-Dstation.home=" + StationHome.path())
                + " --enable-native-access=ALL-UNNAMED -jar " + quote(jar().toString());
    }

    static String quote(String s) {
        // a trailing backslash would escape the closing quote
        return "\"" + (s.endsWith("\\") ? s + "\\" : s) + "\"";
    }

    private static Path jar() {
        try {
            Path p = Path.of(Autostart.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
            if (!Files.isRegularFile(p) || !p.toString().endsWith(".jar")) {
                throw new IllegalStateException("the kernel is not running from a jar: " + p);
            }
            return p;
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final Linker LINKER = Linker.nativeLinker();
    private static SymbolLookup advapi;

    private static synchronized MethodHandle handle(String name, FunctionDescriptor descriptor) {
        if (advapi == null) {
            advapi = SymbolLookup.libraryLookup("advapi32.dll", Arena.global());
        }
        return LINKER.downcallHandle(advapi.find(name).orElseThrow(), descriptor);
    }

    private static MemorySegment utf16(Arena arena, String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_16LE);
        MemorySegment seg = arena.allocate(bytes.length + 2);
        MemorySegment.copy(bytes, 0, seg, java.lang.foreign.ValueLayout.JAVA_BYTE, 0, bytes.length);
        return seg;
    }

    private static MemorySegment openKey(Arena arena) throws Throwable {
        MethodHandle create = handle("RegCreateKeyExW", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        MemorySegment out = arena.allocate(ADDRESS);
        int rc = (int) create.invokeExact(HKEY_CURRENT_USER, utf16(arena, RUN_KEY), 0, MemorySegment.NULL, 0,
                KEY_QUERY_VALUE | KEY_SET_VALUE, MemorySegment.NULL, out, MemorySegment.NULL);
        check("RegCreateKeyExW", rc);
        return out.get(ADDRESS, 0);
    }

    private static void closeKey(MemorySegment key) throws Throwable {
        MethodHandle close = handle("RegCloseKey", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        int rc = (int) close.invokeExact(key);
    }

    private static void write(String command) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment key = openKey(arena);
            try {
                MethodHandle set = handle("RegSetValueExW", FunctionDescriptor.of(JAVA_INT,
                        ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
                MemorySegment data = utf16(arena, command);
                int rc = (int) set.invokeExact(key, utf16(arena, VALUE_NAME), 0, REG_SZ, data, (int) data.byteSize());
                check("RegSetValueExW", rc);
            } finally {
                closeKey(key);
            }
        }
    }

    private static void delete() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment key = openKey(arena);
            try {
                MethodHandle del = handle("RegDeleteValueW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
                int rc = (int) del.invokeExact(key, utf16(arena, VALUE_NAME));
                if (rc != ERROR_FILE_NOT_FOUND) {
                    check("RegDeleteValueW", rc);
                }
            } finally {
                closeKey(key);
            }
        }
    }

    private static String query() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment key = openKey(arena);
            try {
                MethodHandle q = handle("RegQueryValueExW", FunctionDescriptor.of(JAVA_INT,
                        ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
                MemorySegment name = utf16(arena, VALUE_NAME);
                MemorySegment size = arena.allocate(JAVA_INT);
                int rc = (int) q.invokeExact(key, name, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, size);
                if (rc == ERROR_FILE_NOT_FOUND) {
                    return null;
                }
                check("RegQueryValueExW", rc);
                int bytes = size.get(JAVA_INT, 0);
                MemorySegment data = arena.allocate(bytes + 2L);
                size.set(JAVA_INT, 0, bytes);
                rc = (int) q.invokeExact(key, name, MemorySegment.NULL, MemorySegment.NULL, data, size);
                check("RegQueryValueExW", rc);
                String text = new String(data.asSlice(0, size.get(JAVA_INT, 0)).toArray(java.lang.foreign.ValueLayout.JAVA_BYTE),
                        StandardCharsets.UTF_16LE);
                int end = text.indexOf('\0');
                return end < 0 ? text : text.substring(0, end);
            } finally {
                closeKey(key);
            }
        }
    }

    private static void check(String function, int rc) {
        if (rc != ERROR_SUCCESS) {
            throw new IllegalStateException(function + " failed with Windows error " + rc);
        }
    }
}
