package com.boarshead.live.kernel.sync;

public class VerificationException extends Exception {

    public VerificationException(String reason) {
        super(reason);
    }

    public VerificationException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
