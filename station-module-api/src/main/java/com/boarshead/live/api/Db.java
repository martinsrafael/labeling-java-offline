package com.boarshead.live.api;

import java.util.List;
import java.util.Map;

public interface Db {
    List<Map<String, Object>> query(String sql, Object... args);

    int update(String sql, Object... args);
}
