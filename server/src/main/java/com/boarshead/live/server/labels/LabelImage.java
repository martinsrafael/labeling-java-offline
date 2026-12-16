package com.boarshead.live.server.labels;

import java.util.Base64;

// bits holds the picture as base64: one bit per dot, 1 is black, each row padded to a whole byte.
public record LabelImage(String id, String name, int width, int height, String bits) {

    public String field() {
        return "image:" + id;
    }

    public int rowBytes() {
        return (width + 7) / 8;
    }

    public byte[] rows() {
        return Base64.getDecoder().decode(bits);
    }
}
