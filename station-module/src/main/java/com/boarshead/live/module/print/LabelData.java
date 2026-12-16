package com.boarshead.live.module.print;

import java.util.List;
import java.util.Map;

public record LabelData(Map<String, String> values, List<String> warnings) {
}
