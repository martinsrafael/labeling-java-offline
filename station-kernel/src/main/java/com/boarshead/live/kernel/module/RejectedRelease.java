package com.boarshead.live.kernel.module;

public final class RejectedRelease extends RuntimeException {

    public RejectedRelease(String reason) {
        super(reason);
    }

    public RejectedRelease(String reason, Throwable cause) {
        super(reason, cause);
    }

    public String reason() {
        return getMessage();
    }
}
