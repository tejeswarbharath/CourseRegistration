package com.course.registration.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record RegisterCourseRequest(
        @NotNull(message = "userId is required")
        @Positive(message = "userId must be positive")
        Long userId
) {
}
