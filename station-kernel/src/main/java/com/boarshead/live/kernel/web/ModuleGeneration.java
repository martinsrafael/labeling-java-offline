package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Request;
import com.boarshead.live.api.Response;

public interface ModuleGeneration {

    Response handle(Request req) throws Exception;

    String version();

    String uiHash();

    default java.io.InputStream resource(String name) {
        return null;
    }
}
