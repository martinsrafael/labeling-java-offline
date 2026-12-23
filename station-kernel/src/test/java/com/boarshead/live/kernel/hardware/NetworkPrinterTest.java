package com.boarshead.live.kernel.hardware;

import com.boarshead.live.kernel.state.SerialSettings;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NetworkPrinterTest {

    @Test
    void sendsTheJobToTheAddressAndPort() throws Exception {
        try (ServerSocket printer = new ServerSocket(0)) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> readOne(printer));
            new NetworkPrinter("tcp:127.0.0.1:" + printer.getLocalPort()).send("^XA^FDcafé^XZ");
            assertEquals("^XA^FDcafé^XZ", received.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void usesPort9100WhenNoneIsGiven() {
        assertEquals("10.0.0.5:9100", new NetworkPrinter("tcp:10.0.0.5").address());
    }

    @Test
    void stationWithoutComPortsStillPrintsToANetworkPrinter() throws Exception {
        HardwareServiceTest.FakePorts ports = new HardwareServiceTest.FakePorts();
        ports.supported = false;
        try (ServerSocket printer = new ServerSocket(0);
             HardwareService service = new HardwareService(ports)) {
            SerialSettings settings = new SerialSettings("tcp:127.0.0.1:" + printer.getLocalPort(), 9600, "8N1", "",
                    "none", 1000, 0, 0, 203);
            CompletableFuture<String> check = CompletableFuture.supplyAsync(() -> readOne(printer));
            service.apply(SerialSettings.DEFAULT, settings);
            check.get(5, TimeUnit.SECONDS);
            assertEquals("ready", service.printer().status());
            assertEquals(203, service.printerDpi());

            CompletableFuture<String> job = CompletableFuture.supplyAsync(() -> readOne(printer));
            service.print("^XA^XZ");
            assertEquals("^XA^LS0^LT0^XZ", job.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void unreachablePrinterSaysWhere() throws IOException {
        int closed;
        try (ServerSocket s = new ServerSocket(0)) {
            closed = s.getLocalPort();
        }
        IOException e = assertThrows(IOException.class, () -> new NetworkPrinter("tcp:127.0.0.1:" + closed).send("^XA^XZ"));
        assertEquals(true, e.getMessage().startsWith("printer at 127.0.0.1:" + closed + " not reachable"));
    }

    @Test
    void settingsSavedBeforeResolutionExistedLoadAs300() {
        assertEquals(300, new SerialSettings("COM3", 9600, "8N1", "", "none", 1000, 0, 0, 0).dpi());
        assertEquals("E:TT0003M_.TTF", new SerialSettings("COM3", 9600, "8N1", "", "none", 1000, 0, 0, 0, null).font());
    }

    @Test
    void printerThatStopsTakingDataFailsTheJob() throws Exception {
        try (ServerSocket printer = new ServerSocket(0, 1)) {
            CompletableFuture<Socket> held = CompletableFuture.supplyAsync(() -> {
                try {
                    return printer.accept();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
            String job = "^XA" + "X".repeat(16 * 1024 * 1024) + "^XZ";
            NetworkPrinter network = new NetworkPrinter("tcp:127.0.0.1:" + printer.getLocalPort(), 500);
            IOException e = assertThrows(IOException.class, () -> network.send(job));
            assertEquals(true, e.getMessage().contains("stopped taking data"), e.getMessage());
            held.get(5, TimeUnit.SECONDS).close();
        }
    }

    private static String readOne(ServerSocket server) {
        try (Socket s = server.accept(); InputStream in = s.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
