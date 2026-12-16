package com.boarshead.live.server.data;

public class AlreadyExistsException extends RuntimeException {

    public AlreadyExistsException(String id) {
        super(id + " already exists");
    }
}
