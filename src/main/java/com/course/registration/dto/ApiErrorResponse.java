package com.course.registration.dto;

import java.time.Instant;
import java.util.List;

public record ApiErrorResponse(
        int status,
        String errorCode,
        String message,
        List<String> details,
        Instant timestamp
) {
    public ApiErrorResponse(int status, String errorCode, String message, Instant timestamp) {
        this(status, errorCode, message, List.of(), timestamp);
    }
}
