package com.boarshead.live.server.labels;

import java.util.Map;

public record PreviewRequest(Label label, String epn, String upCode, String netWeightLb, String lot,
                             String serial, Map<String, String> custom) {
}
