package com.boarshead.live.server.releases;

import java.nio.file.Path;
import java.util.Map;

public record ReleaseInfo(String version, int releaseSeq, String mainClass, int apiVersion,
                          Map<String, Object> features, Path file) {
}
