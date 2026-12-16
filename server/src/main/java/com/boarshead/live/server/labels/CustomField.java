package com.boarshead.live.server.labels;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CustomField(String id, String name, String prompt, int maxLength, String defaultValue, Boolean showName,
                   String sample) {

    public String field() {
        return "custom:" + id;
    }

    public boolean printsName() {
        return !Boolean.FALSE.equals(showName);
    }
}
