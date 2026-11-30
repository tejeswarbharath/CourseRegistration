package com.course.registration.dto;

import com.course.registration.model.RegistrationStatus;

import java.time.Instant;

public record DropResponse(
        Long registrationId,
        Long courseId,
        String courseCode,
        Long droppedUserId,
        RegistrationStatus status,
        int seatCapacity,
        int enrolledCount,
        Long promotedUserId,
        String promotedUserEmail,
        String message,
        Instant timestamp
) {
}
