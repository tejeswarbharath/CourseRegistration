package com.course.registration.dto;

import com.course.registration.model.RegistrationStatus;

import java.time.Instant;

public record RegistrationResponse(
        Long registrationId,
        Long courseId,
        String courseCode,
        Long userId,
        String userEmail,
        RegistrationStatus status,
        int seatCapacity,
        int enrolledCount,
        Long waitlistPosition,
        String message,
        Instant timestamp
) {
}
