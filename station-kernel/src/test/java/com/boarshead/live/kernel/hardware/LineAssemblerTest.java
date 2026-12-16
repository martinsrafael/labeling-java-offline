package com.boarshead.live.kernel.hardware;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LineAssemblerTest {

    @Test
    void autoSplitsOnCrOrLfAndSkipsEmptyLines() {
        assertEquals(List.of("a", "b", "c"), feed(LineDelimiter.AUTO, "a\r\nb\rc\n\n"));
    }

    @Test
    void crlfKeepsLoneCarriageReturns() {
        assertEquals(List.of("a\rb", "c"), feed(LineDelimiter.CRLF, "a\rb\r\nc\r\n"));
    }

    @Test
    void joinsLinesSplitAcrossReads() {
        LineAssembler assembler = new LineAssembler(LineDelimiter.CR);
        assertEquals(0, assembler.accept(bytes("+0012"), 5).size());
        List<byte[]> lines = assembler.accept(bytes("5.5 kg\r"), 7);
        assertEquals("+00125.5 kg", new String(lines.getFirst(), StandardCharsets.ISO_8859_1));
    }

    @Test
    void emitsOverlongLinesSoTheyStillShowUp() {
        String noDelimiter = "x".repeat(LineAssembler.MAX_LINE_BYTES);
        assertEquals(1, new LineAssembler(LineDelimiter.LF).accept(bytes(noDelimiter), noDelimiter.length()).size());
    }

    private static List<String> feed(LineDelimiter delimiter, String input) {
        return new LineAssembler(delimiter).accept(bytes(input), input.length()).stream()
                .map(b -> new String(b, StandardCharsets.ISO_8859_1))
                .toList();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }
}
