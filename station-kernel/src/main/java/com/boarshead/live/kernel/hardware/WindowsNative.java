package com.boarshead.live.kernel.hardware;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

final class WindowsNative {

    record Result(long value, int error) {
        MemorySegment pointer() {
            return MemorySegment.ofAddress(value);
        }
    }

    final class Function {
        private final String name;
        private final MethodHandle handle;

        private Function(SymbolLookup library, String name, MemoryLayout result, MemoryLayout... arguments) {
            this.name = name;
            handle = linker.downcallHandle(
                    library.find(name).orElseThrow(() -> new UnsatisfiedLinkError("Missing Windows function: " + name)),
                    FunctionDescriptor.of(result, arguments),
                    Linker.Option.captureCallState("GetLastError"));
        }

        Result call(Object... arguments) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment state = arena.allocate(callStateLayout);
                Object[] parameters = new Object[arguments.length + 1];
                parameters[0] = state;
                System.arraycopy(arguments, 0, parameters, 1, arguments.length);
                Object result = handle.invokeWithArguments(parameters);
                long value = result instanceof MemorySegment pointer ? pointer.address() : ((Integer) result).longValue();
                return new Result(value, state.get(JAVA_INT, lastErrorOffset));
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException("Cannot invoke " + name, e);
            }
        }
    }

    private static WindowsNative instance;

    private final Linker linker = Linker.nativeLinker();
    private final MemoryLayout callStateLayout = Linker.Option.captureStateLayout();
    private final long lastErrorOffset = callStateLayout.byteOffset(MemoryLayout.PathElement.groupElement("GetLastError"));

    final Function createFile;
    final Function closeHandle;
    final Function setCommState;
    final Function setCommTimeouts;
    final Function readFile;
    final Function writeFile;
    final Function clearCommError;
    final Function getClassDevs;
    final Function enumDeviceInfo;
    final Function destroyDeviceInfoList;
    final Function getDeviceRegistryProperty;
    final Function openDevRegKey;
    final Function queryRegistryValue;
    final Function closeRegistryKey;
    final Function getParent;
    final Function getDeviceIdSize;
    final Function getDeviceId;
    private final Function formatMessage;

    private WindowsNative() {
        SymbolLookup kernel = library("kernel32.dll");
        createFile = new Function(kernel, "CreateFileW", ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS,
                JAVA_INT, JAVA_INT, ADDRESS);
        closeHandle = new Function(kernel, "CloseHandle", JAVA_INT, ADDRESS);
        setCommState = new Function(kernel, "SetCommState", JAVA_INT, ADDRESS, ADDRESS);
        setCommTimeouts = new Function(kernel, "SetCommTimeouts", JAVA_INT, ADDRESS, ADDRESS);
        readFile = new Function(kernel, "ReadFile", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
        writeFile = new Function(kernel, "WriteFile", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
        clearCommError = new Function(kernel, "ClearCommError", JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
        formatMessage = new Function(kernel, "FormatMessageW", JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT,
                JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);

        SymbolLookup setup = library("setupapi.dll");
        getClassDevs = new Function(setup, "SetupDiGetClassDevsW", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT);
        enumDeviceInfo = new Function(setup, "SetupDiEnumDeviceInfo", JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);
        destroyDeviceInfoList = new Function(setup, "SetupDiDestroyDeviceInfoList", JAVA_INT, ADDRESS);
        getDeviceRegistryProperty = new Function(setup, "SetupDiGetDeviceRegistryPropertyW", JAVA_INT,
                ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS);
        openDevRegKey = new Function(setup, "SetupDiOpenDevRegKey", ADDRESS,
                ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT);

        SymbolLookup registry = library("advapi32.dll");
        queryRegistryValue = new Function(registry, "RegQueryValueExW", JAVA_INT,
                ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS);
        closeRegistryKey = new Function(registry, "RegCloseKey", JAVA_INT, ADDRESS);

        SymbolLookup config = library("cfgmgr32.dll");
        getParent = new Function(config, "CM_Get_Parent", JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT);
        getDeviceIdSize = new Function(config, "CM_Get_Device_ID_Size", JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT);
        getDeviceId = new Function(config, "CM_Get_Device_IDW", JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT);
    }

    static synchronized WindowsNative get() throws IOException {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows") || ADDRESS.byteSize() != 8) {
            throw new IOException("Serial hardware access requires 64-bit Windows (Java FFM); running on "
                    + System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        }
        if (instance == null) {
            try {
                instance = new WindowsNative();
            } catch (RuntimeException | LinkageError e) {
                throw new IOException("Cannot initialize Windows serial APIs; enable native access with "
                        + "--enable-native-access=ALL-UNNAMED: " + e.getMessage(), e);
            }
        }
        return instance;
    }

    private SymbolLookup library(String name) {
        String root = System.getenv("SystemRoot");
        if (root == null || root.isBlank()) {
            throw new IllegalStateException("SystemRoot is not set; cannot locate Windows system libraries");
        }
        return SymbolLookup.libraryLookup(Path.of(root, "System32", name), Arena.global());
    }

    void requireSuccess(Result result, String operation) throws IOException {
        if (result.value() == 0) {
            throw error(operation, result.error());
        }
    }

    IOException error(String operation, int code) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(4096, 2);
            Result result = formatMessage.call(0x00001000 | 0x00000200, MemorySegment.NULL, code, 0,
                    buffer, 2048, MemorySegment.NULL);
            String message = result.value() == 0 ? "" : ": " + wideString(buffer).strip();
            return new IOException(operation + " (Windows error " + Integer.toUnsignedString(code) + message + ")");
        }
    }

    static MemorySegment wideString(Arena arena, String value) {
        byte[] bytes = (value + "\0").getBytes(StandardCharsets.UTF_16LE);
        MemorySegment buffer = arena.allocate(bytes.length, 2);
        buffer.copyFrom(MemorySegment.ofArray(bytes));
        return buffer;
    }

    static String wideString(MemorySegment buffer) {
        return buffer.getString(0, StandardCharsets.UTF_16LE);
    }
}
