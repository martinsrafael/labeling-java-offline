package com.boarshead.live.kernel.web;

import com.boarshead.live.api.Response;

import java.util.HashMap;
import java.util.Map;

public final class WaitingPage {

    private final Views views;

    public WaitingPage(Views views) {
        this.views = views;
    }

    public Response render(String reason) {
        return render(reason, false);
    }

    public Response starting() {
        return render(null, true);
    }

    private Response render(String reason, boolean starting) {
        Map<String, Object> model = new HashMap<>();
        model.put("reason", reason);
        model.put("starting", starting);
        return Response.html(views.render("waiting", model));
    }
}
