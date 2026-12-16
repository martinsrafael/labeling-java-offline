package com.boarshead.live.kernel.hardware;

import java.util.Locale;

/** Identifies a USB-serial adapter by vendor/product id and optional serial number, e.g. {@code usb:0403:6001:A10KXYZ}. */
record UsbSpec(int vendorId, int productId, String serialNumber) {

    static final String PREFIX = "usb:";

    static boolean isUsbSpec(String value) {
        return value.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    static UsbSpec parse(String value) {
        String[] parts = value.substring(PREFIX.length()).split(":", 3);
        if (parts.length < 2) {
            throw new IllegalArgumentException("expected usb:<VID>:<PID>[:<SERIAL>], got: " + value);
        }
        try {
            return new UsbSpec(
                    Integer.parseInt(parts[0], 16),
                    Integer.parseInt(parts[1], 16),
                    parts.length == 3 && !parts[2].isBlank() ? parts[2] : null);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("VID and PID must be hex, got: " + value, e);
        }
    }

    static String format(int vendorId, int productId, String serialNumber) {
        String base = String.format("%s%04X:%04X", PREFIX, vendorId, productId);
        return serialNumber == null || serialNumber.isBlank() ? base : base + ":" + serialNumber;
    }

    boolean matches(int otherVendorId, int otherProductId, String otherSerialNumber) {
        return vendorId == otherVendorId
                && productId == otherProductId
                && (serialNumber == null || serialNumber.equalsIgnoreCase(otherSerialNumber));
    }
}
