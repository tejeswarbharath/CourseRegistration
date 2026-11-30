package com.course.registration.controller;

import com.course.registration.dto.DropResponse;
import com.course.registration.dto.RegisterCourseRequest;
import com.course.registration.dto.RegistrationResponse;
import com.course.registration.service.CourseRegistrationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for course registration (enrollment / FIFO waitlist) and dropping.
 */
@RestController
@RequestMapping("/api/courses/{courseId}/registrations")
@RequiredArgsConstructor
public class CourseRegistrationController {

    private final CourseRegistrationService registrationService;

    @PostMapping
    public ResponseEntity<RegistrationResponse> registerUser(
            @PathVariable Long courseId,
            @Valid @RequestBody RegisterCourseRequest request
    ) {
        RegistrationResponse response = registrationService.registerUser(courseId, request.userId());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<DropResponse> dropUser(
            @PathVariable Long courseId,
            @PathVariable Long userId
    ) {
        DropResponse response = registrationService.dropUser(courseId, userId);
        return ResponseEntity.ok(response);
    }
}
