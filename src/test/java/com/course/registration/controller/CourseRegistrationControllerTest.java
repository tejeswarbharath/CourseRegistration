package com.course.registration.controller;

import com.course.registration.dto.DropResponse;
import com.course.registration.dto.RegistrationResponse;
import com.course.registration.exception.DuplicateRegistrationException;
import com.course.registration.exception.GlobalExceptionHandler;
import com.course.registration.exception.InvalidDropException;
import com.course.registration.exception.PrerequisiteNotMetException;
import com.course.registration.model.RegistrationStatus;
import com.course.registration.service.CourseRegistrationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CourseRegistrationController.class)
@Import(GlobalExceptionHandler.class)
class CourseRegistrationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CourseRegistrationService registrationService;

    @Test
    void registerEndpointReturnsCreatedWhenEnrolled() throws Exception {
        RegistrationResponse response = new RegistrationResponse(
                100L, 1L, "CS-501", 5L, "student5@university.edu",
                RegistrationStatus.ENROLLED, 10, 1, null,
                "User enrolled successfully", Instant.now()
        );
        when(registrationService.registerUser(1L, 5L)).thenReturn(response);

        mockMvc.perform(post("/api/courses/1/registrations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":5}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registrationId").value(100))
                .andExpect(jsonPath("$.status").value("ENROLLED"))
                .andExpect(jsonPath("$.enrolledCount").value(1))
                .andExpect(jsonPath("$.seatCapacity").value(10));
    }

    @Test
    void registerEndpointReturns422WhenPrerequisiteFails() throws Exception {
        when(registrationService.registerUser(1L, 99L))
                .thenThrow(new PrerequisiteNotMetException(
                        "Prerequisite check failed",
                        List.of("Age must be greater than 19 (actual: 19)")
                ));

        mockMvc.perform(post("/api/courses/1/registrations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":99}"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.errorCode").value("PREREQUISITE_NOT_MET"))
                .andExpect(jsonPath("$.details[0]").value("Age must be greater than 19 (actual: 19)"));
    }

    @Test
    void registerEndpointReturns409OnDuplicateRegistration() throws Exception {
        when(registrationService.registerUser(1L, 5L))
                .thenThrow(new DuplicateRegistrationException("User 5 is already ENROLLED"));

        mockMvc.perform(post("/api/courses/1/registrations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":5}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_REGISTRATION"));
    }

    @Test
    void dropEndpointReturnsOkWithPromotedUser() throws Exception {
        DropResponse response = new DropResponse(
                100L, 1L, "CS-501", 5L, RegistrationStatus.DROPPED,
                10, 10, 11L, "student11@university.edu",
                "User dropped from course and waitlisted user 11 was promoted via FIFO",
                Instant.now()
        );
        when(registrationService.dropUser(1L, 5L)).thenReturn(response);

        mockMvc.perform(delete("/api/courses/1/registrations/5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DROPPED"))
                .andExpect(jsonPath("$.promotedUserId").value(11))
                .andExpect(jsonPath("$.enrolledCount").value(10));
    }

    @Test
    void dropEndpointReturns409OnRepeatedDrop() throws Exception {
        when(registrationService.dropUser(1L, 5L))
                .thenThrow(new InvalidDropException("User 5 has already dropped course CS-501"));

        mockMvc.perform(delete("/api/courses/1/registrations/5"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DROP"));
    }
}
