package com.boarshead.live.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ResponseTest {

    @Test
    void htmlIsUtf8WithStatus200() {
        Response r = Response.html("<p>é");
        assertEquals(200, r.status());
        assertEquals("text/html; charset=utf-8", r.contentType());
        assertArrayEquals("<p>é".getBytes(StandardCharsets.UTF_8), r.body());
    }

    @Test
    void redirectIs303WithLocation() {
        Response r = Response.redirect("/x");
        assertEquals(303, r.status());
        assertEquals("/x", r.headers().get("Location"));
    }

    @Test
    void jsonAndStatusFactories() {
        assertEquals("application/json; charset=utf-8", Response.json("{}").contentType());
        Response s = Response.status(404, "nope");
        assertEquals(404, s.status());
        assertArrayEquals("nope".getBytes(StandardCharsets.UTF_8), s.body());
    }
}
