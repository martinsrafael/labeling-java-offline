package com.boarshead.live.kernel.hardware;

import com.boarshead.live.api.PrinterState;
import com.boarshead.live.api.ScaleReading;
import com.boarshead.live.kernel.state.SerialSettings;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HardwareServiceTest {

    private static final SerialSettings SCALE = new SerialSettings("COM4", 9600, "8N1", "CRLF", "none");
    private static final SerialSettings PRINTER = new SerialSettings("COM3", 9600, "8N1", "CRLF", "none");

    static final class FakePorts implements PortOpener {
        boolean supported = true;
        List<String> missing = new ArrayList<>();
        final List<Boolean> scaleClosed = new ArrayList<>();
        final AtomicInteger sendsStarted = new AtomicInteger();
        final AtomicInteger concurrent = new AtomicInteger();
        final AtomicInteger maxConcurrent = new AtomicInteger();
        final List<String> sent = new ArrayList<>();
        volatile boolean failNextSend;
        volatile CountDownLatch holdSend = new CountDownLatch(0);
        Consumer<ScaleReader.ScaleEvent> lastListener;
        final Object readerLock = new Object();
        boolean lockedLinks;
        volatile CountDownLatch printerSendStarted = new CountDownLatch(0);

        @Override
        public boolean supported() {
            return supported;
        }

        @Override
        public List<SerialPorts.PortInfo> list() {
            return !supported ? List.of() : List.of(new SerialPorts.PortInfo("COM4", "USB Serial", "FTDI", null, null, null, null));
        }

        @Override
        public void check(String port) throws IOException {
            if (missing.contains(port)) {
                throw new IOException(port + ": The system cannot find the file specified.");
            }
        }

        @Override
        public ScaleLink openScale(String port, int baud, SerialFraming framing, LineDelimiter delimiter,
                                   int readTimeoutMs,
                                   Consumer<ScaleReader.ScaleEvent> listener) {
            lastListener = listener;
            int index = scaleClosed.size();
            scaleClosed.add(false);
            if (missing.contains(port)) {
                listener.accept(new ScaleReader.Status("error", port + ": The system cannot find the file specified."));
            } else {
                listener.accept(new ScaleReader.Status("open", null));
            }
            return () -> {
                if (lockedLinks) {
                    synchronized (readerLock) {
                        listener.accept(new ScaleReader.Status("closed", null));
                    }
                    return;
                }
                scaleClosed.set(index, true);
                listener.accept(new ScaleReader.Status("closed", null));
            };
        }

        @Override
        public LabelPrinter printer(String port, int baud, SerialFraming framing, FlowControl flow) {
            return new LabelPrinter() {
                @Override
                public void send(String zpl) throws InterruptedException, IOException {
                    if (failNextSend) {
                        failNextSend = false;
                        throw new IOException("write failed");
                    }
                    sendsStarted.incrementAndGet();
                    printerSendStarted.countDown();
                    int now = concurrent.incrementAndGet();
                    maxConcurrent.accumulateAndGet(now, Math::max);
                    try {
                        holdSend.await();
                        synchronized (sent) {
                            sent.add(zpl);
                        }
                    } finally {
                        concurrent.decrementAndGet();
                    }
                }
            };
        }
    }

    @Test
    void apply_withMissingPort_setsErrorStatus_andKeepsRunning() {
        FakePorts fake = new FakePorts();
        fake.missing.add("COM4");
        fake.missing.add("COM3");
        HardwareService service = new HardwareService(fake);

        assertDoesNotThrow(() -> service.apply(SCALE, PRINTER));

        assertTrue(service.scale().status().startsWith("error: COM4"), service.scale().status());
        assertEquals("offline", service.printer().status());
        assertTrue(service.printer().detail().contains("COM3"), service.printer().detail());
        assertDoesNotThrow(() -> service.apply(SCALE, PRINTER));
    }

    @Test
    void apply_twice_closesPreviousPorts() {
        FakePorts fake = new FakePorts();
        HardwareService service = new HardwareService(fake);

        service.apply(SCALE, PRINTER);
        service.apply(SCALE, PRINTER);

        assertEquals(List.of(true, false), fake.scaleClosed);
    }

    @Test
    void apply_onNonWindows_setsStatusAndDoesNotThrow() {
        FakePorts fake = new FakePorts();
        fake.supported = false;
        HardwareService service = new HardwareService(fake);

        assertDoesNotThrow(() -> service.apply(SCALE, PRINTER));

        assertEquals("error: COM ports need Windows", service.scale().status());
        assertEquals("error", service.printer().status());
        assertEquals("COM ports need Windows", service.printer().detail());
        assertTrue(fake.scaleClosed.isEmpty());
        assertTrue(service.ports().isEmpty());
    }

    @Test
    void apply_withBlankPorts_reportsNotConfigured() {
        HardwareService service = new HardwareService(new FakePorts());

        service.apply(SerialSettings.DEFAULT, SerialSettings.DEFAULT);

        assertEquals("not configured", service.scale().status());
        assertEquals("offline", service.printer().status());
        assertEquals("not configured", service.printer().detail());
        assertThrows(IOException.class, () -> service.print("^XA^XZ"));
    }

    @Test
    void scale_reportsReadingFromReader() {
        FakePorts fake = new FakePorts();
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);

        assertEquals("no data", service.scale().status());
        fake.lastListener.accept(new ScaleReader.Reading("ST,GS,   1.50lb", "", new WeightLineParser.ParsedWeight(1.5, true),
                Instant.now().toString()));

        ScaleReading reading = service.scale();
        assertEquals("ok", reading.status());
        assertEquals("1.50", reading.weight());
        assertEquals("lb", reading.unit());
        assertTrue(reading.stable());
    }

    @Test
    void ports_listsDetectedPorts() {
        HardwareService service = new HardwareService(new FakePorts());

        List<PortChoice> ports = service.ports();

        assertEquals(1, ports.size());
        assertEquals("COM4", ports.get(0).id());
        assertTrue(ports.get(0).label().contains("USB Serial"));
    }

    @Test
    void print_sendsZpl_andReportsReady() throws Exception {
        FakePorts fake = new FakePorts();
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);

        service.print("^XA^XZ");

        assertEquals(List.of("^XA^LS0^LT0^XZ"), fake.sent);
        assertEquals("ready", service.printer().status());
    }

    @Test
    void print_whileAnotherPrintRuns_waitsForIt() throws Exception {
        FakePorts fake = new FakePorts();
        fake.holdSend = new CountDownLatch(1);
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);

        Thread first = Thread.ofPlatform().start(() -> print(service, "one"));
        awaitTrue(() -> fake.sendsStarted.get() == 1);
        Thread second = Thread.ofPlatform().start(() -> print(service, "two"));
        Thread.sleep(200);

        assertEquals(1, fake.sendsStarted.get());
        fake.holdSend.countDown();
        first.join(5000);
        second.join(5000);

        assertEquals(2, fake.sendsStarted.get());
        assertEquals(1, fake.maxConcurrent.get());
        assertEquals(List.of("one", "two"), fake.sent);
    }

    @Test
    void printInProgress_trueDuringPrint() throws Exception {
        FakePorts fake = new FakePorts();
        fake.holdSend = new CountDownLatch(1);
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);
        assertFalse(service.printInProgress());

        Thread printing = Thread.ofPlatform().start(() -> print(service, "one"));
        awaitTrue(service::printInProgress);
        assertEquals("busy", service.printer().status());

        fake.holdSend.countDown();
        printing.join(5000);

        assertFalse(service.printInProgress());
    }

    private static void print(HardwareService service, String zpl) {
        try {
            service.print(zpl);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void apply_concurrentWithReaderFailureCallback_doesNotDeadlock() {
        FakePorts fake = new FakePorts();
        fake.lockedLinks = true;
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            for (int i = 0; i < 50; i++) {
                Consumer<ScaleReader.ScaleEvent> listener = fake.lastListener;
                Thread reader = Thread.ofPlatform().start(() -> {
                    synchronized (fake.readerLock) {
                        sleepQuietly(2);
                        listener.accept(new ScaleReader.Status("error", "COM4: unplugged"));
                    }
                });
                service.apply(SCALE, PRINTER);
                reader.join();
            }
        });
    }

    @Test
    void apply_whilePrintRuns_waitsAndKeepsNewPrinterState() throws Exception {
        FakePorts fake = new FakePorts();
        fake.holdSend = new CountDownLatch(1);
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);
        fake.printerSendStarted = new CountDownLatch(1);
        Thread printing = Thread.ofPlatform().start(() -> print(service, "one"));
        fake.printerSendStarted.await(5, TimeUnit.SECONDS);
        fake.missing.add("COM7");

        Thread applying = Thread.ofPlatform().start(() ->
                service.apply(SCALE, new SerialSettings("COM7", 9600, "8N1", "CRLF", "none")));
        Thread.sleep(200);
        assertTrue(applying.isAlive());

        fake.holdSend.countDown();
        printing.join(5000);
        applying.join(5000);

        assertEquals("offline", service.printer().status());
        assertTrue(service.printer().detail().contains("COM7"));
    }

    @Test
    void scale_afterOpenFailure_keepsErrorUntilNextReading() {
        FakePorts fake = new FakePorts();
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);
        Consumer<ScaleReader.ScaleEvent> reader = fake.lastListener;

        reader.accept(new ScaleReader.Status("error", "COM4: access denied"));
        reader.accept(new ScaleReader.Status("closed", "COM4: access denied"));
        assertEquals("error: COM4: access denied", service.scale().status());
        reader.accept(new ScaleReader.Status("connecting", "COM4: access denied"));
        assertEquals("error: COM4: access denied", service.scale().status());
        reader.accept(new ScaleReader.Status("open", null));
        assertEquals("error: COM4: access denied", service.scale().status());

        reader.accept(new ScaleReader.Reading("ST,GS,   1.00lb", "", new WeightLineParser.ParsedWeight(1.0, true),
                Instant.now().toString()));
        assertEquals("ok", service.scale().status());
    }

    @Test
    void print_afterFailedPrint_usesConfiguredPortAndEndsReady() throws Exception {
        FakePorts fake = new FakePorts();
        HardwareService service = new HardwareService(fake);
        service.apply(SCALE, PRINTER);
        fake.failNextSend = true;

        assertThrows(IOException.class, () -> service.print("one"));
        assertEquals("error", service.printer().status());
        service.print("two");

        assertEquals("ready", service.printer().status());
        assertEquals("COM3", service.printer().detail());
        assertEquals(List.of("two"), fake.sent);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
