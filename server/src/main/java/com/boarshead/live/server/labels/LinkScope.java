package com.boarshead.live.server.labels;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class LinkScope {

    public static final LinkScope ALL = new LinkScope(null);

    private final List<String> codes;

    private LinkScope(List<String> codes) {
        this.codes = codes;
    }

    public static LinkScope of(List<String> codes) {
        return new LinkScope(List.copyOf(codes));
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static LinkScope fromJson(JsonNode node) {
        if (node == null || node.isNull() || (node.isTextual() && "all".equals(node.asText()))) {
            return ALL;
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("must be \"all\" or a list of codes");
        }
        List<String> codes = new ArrayList<>();
        for (JsonNode code : node) {
            if (!code.isTextual() || code.asText().isBlank()) {
                throw new IllegalArgumentException("codes must be non-empty strings");
            }
            codes.add(code.asText());
        }
        return of(codes);
    }

    @JsonValue
    public Object toJson() {
        return codes == null ? "all" : codes;
    }

    public boolean all() {
        return codes == null;
    }

    public List<String> codes() {
        return codes == null ? List.of() : codes;
    }

    public boolean includes(String code) {
        return codes == null || codes.contains(code);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LinkScope scope && Objects.equals(codes, scope.codes);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(codes);
    }

    @Override
    public String toString() {
        return String.valueOf(toJson());
    }
}
