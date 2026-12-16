package com.boarshead.live.kernel.db;

import java.sql.SQLException;

public final class DbException extends RuntimeException {
    public DbException(SQLException cause) {
        super(cause.getMessage(), cause);
    }
}
