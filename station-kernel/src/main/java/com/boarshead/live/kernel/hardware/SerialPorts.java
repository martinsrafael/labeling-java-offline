package com.boarshead.live.kernel.hardware;

import java.io.IOException;
import java.util.List;

final class SerialPorts {

    record PortInfo(
            String path,
            String description,
            String manufacturer,
            String vendorId,
            String productId,
            String serialNumber,
            String usbSpec) {
    }

    private SerialPorts() {
    }

    static List<PortInfo> list() throws IOException {
        return WindowsPorts.list();
    }

    static String resolve(String portSpec) throws IOException {
        if (UsbSpec.isUsbSpec(portSpec)) {
            UsbSpec spec = UsbSpec.parse(portSpec);
            return list().stream()
                    .filter(p -> p.vendorId() != null && p.productId() != null
                            && spec.matches(Integer.parseInt(p.vendorId(), 16),
                            Integer.parseInt(p.productId(), 16), p.serialNumber()))
                    .map(PortInfo::path)
                    .findFirst()
                    .orElseThrow(() -> new IOException("no serial port matches " + portSpec + " (adapter unplugged?)"));
        }
        WindowsSerialPort.devicePath(portSpec);
        return portSpec;
    }
}
