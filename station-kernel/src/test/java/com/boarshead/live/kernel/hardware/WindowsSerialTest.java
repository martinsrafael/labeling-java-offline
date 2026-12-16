package com.boarshead.live.kernel.hardware;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.List;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WindowsSerialTest {

    @Test
    void layoutsMatchWin64Abi() {
        assertEquals(28, WindowsSerialPort.DCB.byteSize());
        assertEquals(4, WindowsSerialPort.DCB.byteAlignment());
        assertEquals(18, offset(WindowsSerialPort.DCB, "byteSize"));
        assertEquals(20, offset(WindowsSerialPort.DCB, "stopBits"));
        assertEquals(26, offset(WindowsSerialPort.DCB, "reserved1"));
        assertEquals(20, WindowsSerialPort.TIMEOUTS.byteSize());
        assertEquals(12, WindowsSerialPort.COMSTAT.byteSize());
        assertEquals(8, offset(WindowsSerialPort.COMSTAT, "outputQueue"));
        assertEquals(32, WindowsPorts.DEVICE_INFO.byteSize());
        assertEquals(20, offset(WindowsPorts.DEVICE_INFO, "devInst"));
        assertEquals(24, offset(WindowsPorts.DEVICE_INFO, "reserved"));
    }

    @Test
    void configuresBinary8N1WithoutFlowControl() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment dcb = arena.allocate(WindowsSerialPort.DCB);
            dcb.fill((byte) 0xff);
            WindowsSerialPort.configureDcb(dcb, 9600, SerialFraming.DEFAULT, FlowControl.NONE);
            assertEquals(28, dcb.get(JAVA_INT, 0));
            assertEquals(9600, dcb.get(JAVA_INT, 4));
            assertEquals(0x1091, dcb.get(JAVA_INT, 8));
            assertEquals(8, dcb.get(JAVA_BYTE, 18));
            assertEquals(0, dcb.get(JAVA_BYTE, 19));
            assertEquals(0, dcb.get(JAVA_BYTE, 20));
            assertEquals(0x11, dcb.get(JAVA_BYTE, 21));
            assertEquals(0x13, dcb.get(JAVA_BYTE, 22));
            assertEquals(0, dcb.get(JAVA_BYTE, 23));
            assertEquals(0, dcb.get(JAVA_BYTE, 26));
        }
    }

    @Test
    void configuresParityStopBitsAndSoftwareFlowControl() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment dcb = arena.allocate(WindowsSerialPort.DCB);
            WindowsSerialPort.configureDcb(dcb, 19200, SerialFraming.parse("7E2"), FlowControl.XONXOFF);
            assertEquals(19200, dcb.get(JAVA_INT, 4));
            assertEquals(0x1393, dcb.get(JAVA_INT, 8));
            assertEquals(7, dcb.get(JAVA_BYTE, 18));
            assertEquals(2, dcb.get(JAVA_BYTE, 19));
            assertEquals(2, dcb.get(JAVA_BYTE, 20));
        }
    }

    @Test
    void configuresRtsCtsInsteadOfSoftwareFlowControl() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment dcb = arena.allocate(WindowsSerialPort.DCB);
            WindowsSerialPort.configureDcb(dcb, 9600, SerialFraming.DEFAULT, FlowControl.RTSCTS);
            assertEquals(0x2095, dcb.get(JAVA_INT, 8));
        }
    }

    @Test
    void mapsEveryParityToWindowsValues() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment dcb = arena.allocate(WindowsSerialPort.DCB);
            String parities = "NOEMS";
            for (int index = 0; index < parities.length(); index++) {
                WindowsSerialPort.configureDcb(dcb, 9600,
                        SerialFraming.parse("8" + parities.charAt(index) + "1"), FlowControl.NONE);
                assertEquals(index, dcb.get(JAVA_BYTE, 19));
            }
        }
    }

    @Test
    void readsOnFirstByteAndBoundsIdleReadsAndWrites() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment timeouts = arena.allocate(WindowsSerialPort.TIMEOUTS);
            WindowsSerialPort.configureTimeouts(timeouts, 1000, 15000);
            assertEquals(-1, timeouts.get(JAVA_INT, 0));
            assertEquals(-1, timeouts.get(JAVA_INT, 4));
            assertEquals(1000, timeouts.get(JAVA_INT, 8));
            assertEquals(0, timeouts.get(JAVA_INT, 12));
            assertEquals(15000, timeouts.get(JAVA_INT, 16));
        }
    }

    @Test
    void usesWindowsDeviceNamespaceIncludingComNumbersAboveNine() throws IOException {
        assertEquals("\\\\.\\COM6", WindowsSerialPort.devicePath("com6"));
        assertEquals("\\\\.\\COM123", WindowsSerialPort.devicePath("COM123"));
        assertEquals("COM6", SerialPorts.resolve("COM6"));
        for (String invalid : List.of("COM0", "COM-1", "COM6/file", "file.txt", "/dev/ttyUSB0")) {
            assertThrows(IllegalArgumentException.class, () -> WindowsSerialPort.devicePath(invalid));
        }
    }

    @Test
    void encodesNullTerminatedUtf16WindowsStrings() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment text = WindowsNative.wideString(arena, "COM6");
            assertEquals(10, text.byteSize());
            assertEquals(0, text.get(JAVA_BYTE, 8));
            assertEquals(0, text.get(JAVA_BYTE, 9));
            assertEquals("COM6", WindowsNative.wideString(text));
        }
    }

    @Test
    void encodesPortsClassGuidInWindowsByteOrder() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment guid = WindowsPorts.portsClassGuid(arena);
            assertEquals(0x4d36e978, guid.get(JAVA_INT, 0));
            assertEquals(0x78, Byte.toUnsignedInt(guid.get(JAVA_BYTE, 0)));
            assertEquals(0xbf, Byte.toUnsignedInt(guid.get(JAVA_BYTE, 8)));
            assertEquals(0x18, Byte.toUnsignedInt(guid.get(JAVA_BYTE, 15)));
        }
    }

    @Test
    void readsRealUsbSerialButNotGeneratedLocationOrInterfaceIds() {
        WindowsPorts.UsbIdentity identity = WindowsPorts.identityFromInstanceId("USB\\VID_0403&PID_6001\\A10KXYZ");
        assertEquals(new WindowsPorts.UsbIdentity(0x0403, 0x6001, "A10KXYZ"), identity);
        assertNull(WindowsPorts.identityFromInstanceId("USB\\VID_0403&PID_6001\\6&1234&0&2").serialNumber());
        assertNull(WindowsPorts.identityFromInstanceId("USB\\VID_0403&PID_6001&MI_00\\A10KXYZ").serialNumber());
        assertEquals(new WindowsPorts.UsbIdentity(0x0403, 0x6001, null),
                WindowsPorts.identityFromInstanceId("FTDIBUS\\VID_0403+PID_6001+A10KXYZA\\0000"));
        assertNull(WindowsPorts.identityFromInstanceId("ACPI\\PNP0501\\0"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void reportsUnsupportedHostWithoutLoadingWindowsLibraries() {
        IOException error = assertThrows(IOException.class, WindowsNative::get);
        assertTrue(error.getMessage().contains("requires 64-bit Windows"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void loadsSystemApisAndEnumeratesPorts() throws IOException {
        assertNotNull(WindowsNative.get());
        for (SerialPorts.PortInfo port : SerialPorts.list()) {
            assertTrue(port.path().matches("(?i)COM[1-9][0-9]*"));
            assertNotNull(port.description());
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void missingPortReportsWindowsErrorWithoutHanging() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            IOException error = assertThrows(IOException.class, () -> {
                try (WindowsSerialPort ignored = WindowsSerialPort.open("COM2147483647", 9600,
                        SerialFraming.DEFAULT, FlowControl.NONE, 1000, 15000)) {
                    throw new AssertionError("Unexpected serial device");
                }
            });
            assertTrue(error.getMessage().contains("Windows error"));
            assertFalse(error.getMessage().contains("jSerialComm"));
        });
    }

    private static long offset(MemoryLayout layout, String name) {
        return layout.byteOffset(MemoryLayout.PathElement.groupElement(name));
    }
}
