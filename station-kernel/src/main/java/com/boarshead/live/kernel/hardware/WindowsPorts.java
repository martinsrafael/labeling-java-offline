package com.boarshead.live.kernel.hardware;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

final class WindowsPorts {

    record UsbIdentity(int vendorId, int productId, String serialNumber) {
    }

    static final MemoryLayout DEVICE_INFO = MemoryLayout.structLayout(
            JAVA_INT.withName("size"), MemoryLayout.sequenceLayout(16, JAVA_BYTE).withName("classGuid"),
            JAVA_INT.withName("devInst"), ADDRESS.withName("reserved"));
    private static final Pattern USB_IDS = Pattern.compile("(?i)VID_([0-9A-F]{4})[&+]PID_([0-9A-F]{4})");
    private static final int ERROR_FILE_NOT_FOUND = 2;
    private static final int ERROR_INVALID_DATA = 13;
    private static final int ERROR_INSUFFICIENT_BUFFER = 122;
    private static final int ERROR_NO_MORE_ITEMS = 259;
    private static final int CR_NO_SUCH_DEVNODE = 0x0d;
    private static final int PRESENT_DEVICES = 2;
    private static final int FRIENDLY_NAME = 12;
    private static final int DEVICE_DESCRIPTION = 0;
    private static final int MANUFACTURER = 11;
    private static final int GLOBAL_SCOPE = 1;
    private static final int DEVICE_REGISTRY_KEY = 1;
    private static final int QUERY_VALUE = 1;
    private static final int REGISTRY_STRING = 1;

    private WindowsPorts() {
    }

    static List<SerialPorts.PortInfo> list() throws IOException {
        WindowsNative api = WindowsNative.get();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment guid = portsClassGuid(arena);
            WindowsNative.Result result = api.getClassDevs.call(guid, MemorySegment.NULL, MemorySegment.NULL, PRESENT_DEVICES);
            if (result.value() == -1) {
                throw api.error("SetupDiGetClassDevsW (ports)", result.error());
            }
            try (DeviceSet devices = new DeviceSet(api, result.pointer())) {
                List<SerialPorts.PortInfo> ports = new ArrayList<>();
                for (int index = 0; ; index++) {
                    try (Arena itemArena = Arena.ofConfined()) {
                        MemorySegment info = itemArena.allocate(DEVICE_INFO);
                        info.set(JAVA_INT, 0, (int) DEVICE_INFO.byteSize());
                        WindowsNative.Result next = api.enumDeviceInfo.call(devices.handle(), index, info);
                        if (next.value() == 0 && next.error() == ERROR_NO_MORE_ITEMS) {
                            break;
                        }
                        api.requireSuccess(next, "SetupDiEnumDeviceInfo");
                        String name = portName(api, devices.handle(), info, itemArena);
                        if (name == null || !name.matches("(?i)COM[1-9][0-9]*")) {
                            continue;
                        }
                        String description = property(api, devices.handle(), info, FRIENDLY_NAME, itemArena);
                        if (description == null) {
                            description = property(api, devices.handle(), info, DEVICE_DESCRIPTION, itemArena);
                        }
                        String manufacturer = property(api, devices.handle(), info, MANUFACTURER, itemArena);
                        UsbIdentity usb = usbIdentity(api, info.get(JAVA_INT, 20), itemArena);
                        ports.add(new SerialPorts.PortInfo(name, description == null ? name : description, manufacturer,
                                usb == null ? null : String.format("%04X", usb.vendorId()),
                                usb == null ? null : String.format("%04X", usb.productId()),
                                usb == null ? null : usb.serialNumber(),
                                usb == null ? null : UsbSpec.format(usb.vendorId(), usb.productId(), usb.serialNumber())));
                    }
                }
                ports.sort(Comparator.comparing(SerialPorts.PortInfo::path, String.CASE_INSENSITIVE_ORDER));
                return List.copyOf(ports);
            }
        }
    }

    static MemorySegment portsClassGuid(Arena arena) {
        MemorySegment guid = arena.allocate(16, 4);
        guid.set(JAVA_INT, 0, 0x4d36e978);
        guid.set(JAVA_SHORT, 4, (short) 0xe325);
        guid.set(JAVA_SHORT, 6, (short) 0x11ce);
        guid.asSlice(8).copyFrom(MemorySegment.ofArray(new byte[] {
                (byte) 0xbf, (byte) 0xc1, 0x08, 0x00, 0x2b, (byte) 0xe1, 0x03, 0x18
        }));
        return guid;
    }

    private static String portName(WindowsNative api, MemorySegment devices, MemorySegment info, Arena arena)
            throws IOException {
        WindowsNative.Result opened = api.openDevRegKey.call(devices, info, GLOBAL_SCOPE, 0,
                DEVICE_REGISTRY_KEY, QUERY_VALUE);
        if (opened.value() == -1) {
            if (opened.error() == ERROR_FILE_NOT_FOUND) {
                return null;
            }
            throw api.error("SetupDiOpenDevRegKey", opened.error());
        }
        try (RegistryKey key = new RegistryKey(api, opened.pointer())) {
            MemorySegment name = WindowsNative.wideString(arena, "PortName");
            MemorySegment type = arena.allocate(JAVA_INT);
            MemorySegment size = arena.allocate(JAVA_INT);
            WindowsNative.Result query = api.queryRegistryValue.call(key.handle(), name, MemorySegment.NULL,
                    type, MemorySegment.NULL, size);
            if (query.value() == ERROR_FILE_NOT_FOUND) {
                return null;
            }
            if (query.value() != 0) {
                throw api.error("RegQueryValueExW PortName", (int) query.value());
            }
            int bytes = size.get(JAVA_INT, 0);
            if (type.get(JAVA_INT, 0) != REGISTRY_STRING || bytes < 2) {
                throw new IOException("PortName is not a registry string");
            }
            MemorySegment buffer = arena.allocate(bytes + 2L, 2);
            WindowsNative.Result read = api.queryRegistryValue.call(key.handle(), name, MemorySegment.NULL,
                    type, buffer, size);
            if (read.value() != 0) {
                throw api.error("RegQueryValueExW PortName", (int) read.value());
            }
            return WindowsNative.wideString(buffer);
        }
    }

    private static String property(WindowsNative api, MemorySegment devices, MemorySegment info, int property, Arena arena)
            throws IOException {
        MemorySegment type = arena.allocate(JAVA_INT);
        MemorySegment size = arena.allocate(JAVA_INT);
        WindowsNative.Result query = api.getDeviceRegistryProperty.call(devices, info, property, type,
                MemorySegment.NULL, 0, size);
        if (query.value() == 0 && (query.error() == ERROR_INVALID_DATA || query.error() == ERROR_FILE_NOT_FOUND)) {
            return null;
        }
        if (query.value() == 0 && query.error() != ERROR_INSUFFICIENT_BUFFER) {
            throw api.error("SetupDiGetDeviceRegistryPropertyW " + property, query.error());
        }
        int bytes = size.get(JAVA_INT, 0);
        if (bytes < 2) {
            return null;
        }
        MemorySegment buffer = arena.allocate(bytes + 2L, 2);
        api.requireSuccess(api.getDeviceRegistryProperty.call(devices, info, property, type, buffer, bytes, size),
                "SetupDiGetDeviceRegistryPropertyW " + property);
        if (type.get(JAVA_INT, 0) != REGISTRY_STRING) {
            throw new IOException("Device property " + property + " is not a registry string");
        }
        String value = WindowsNative.wideString(buffer).strip();
        return value.isEmpty() ? null : value;
    }

    private static UsbIdentity usbIdentity(WindowsNative api, int devInst, Arena arena) throws IOException {
        UsbIdentity fallback = null;
        MemorySegment parent = arena.allocate(JAVA_INT);
        MemorySegment size = arena.allocate(JAVA_INT);
        while (true) {
            requireConfigSuccess(api.getDeviceIdSize.call(size, devInst, 0), "CM_Get_Device_ID_Size");
            int chars = Math.addExact(size.get(JAVA_INT, 0), 1);
            MemorySegment buffer = arena.allocate(Math.multiplyExact((long) chars, 2), 2);
            requireConfigSuccess(api.getDeviceId.call(devInst, buffer, chars, 0), "CM_Get_Device_IDW");
            String id = WindowsNative.wideString(buffer);
            String upper = id.toUpperCase(Locale.ROOT);
            UsbIdentity identity = identityFromInstanceId(id);
            if (identity != null) {
                if (fallback == null) {
                    fallback = identity;
                }
                if (upper.startsWith("USB\\") && !upper.contains("&MI_")) {
                    return identity;
                }
            }
            WindowsNative.Result result = api.getParent.call(parent, devInst, 0);
            if (result.value() == CR_NO_SUCH_DEVNODE) {
                return fallback;
            }
            requireConfigSuccess(result, "CM_Get_Parent");
            devInst = parent.get(JAVA_INT, 0);
        }
    }

    static UsbIdentity identityFromInstanceId(String id) {
        String upper = id.toUpperCase(Locale.ROOT);
        if (!upper.startsWith("USB\\") && !upper.startsWith("FTDIBUS\\")) {
            return null;
        }
        Matcher match = USB_IDS.matcher(id);
        if (!match.find()) {
            return null;
        }
        String serial = null;
        String[] parts = id.split("\\\\", 3);
        // Ampersands mark Windows-generated location IDs, not adapter serial numbers.
        if (upper.startsWith("USB\\") && !upper.contains("&MI_") && parts.length == 3
                && !parts[2].isBlank() && !parts[2].contains("&")) {
            serial = parts[2];
        }
        return new UsbIdentity(Integer.parseInt(match.group(1), 16), Integer.parseInt(match.group(2), 16), serial);
    }

    private static void requireConfigSuccess(WindowsNative.Result result, String operation) throws IOException {
        if (result.value() != 0) {
            throw new IOException(operation + " failed (CONFIGRET 0x" + Long.toHexString(result.value()) + ")");
        }
    }

    private record DeviceSet(WindowsNative api, MemorySegment handle) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            api.requireSuccess(api.destroyDeviceInfoList.call(handle), "SetupDiDestroyDeviceInfoList");
        }
    }

    private record RegistryKey(WindowsNative api, MemorySegment handle) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            WindowsNative.Result result = api.closeRegistryKey.call(handle);
            if (result.value() != 0) {
                throw api.error("RegCloseKey", (int) result.value());
            }
        }
    }
}
