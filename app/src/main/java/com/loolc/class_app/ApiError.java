package com.loolc.class_app;

final class ApiError extends Exception {
    final int status;

    ApiError(String message, int status) {
        super(message);
        this.status = status;
    }

    ApiError(String message) {
        this(message, 502);
    }
}
