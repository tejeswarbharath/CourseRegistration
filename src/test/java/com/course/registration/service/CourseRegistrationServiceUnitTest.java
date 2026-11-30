package com.course.registration.service;

import com.course.registration.dto.DropResponse;
import com.course.registration.dto.RegistrationResponse;
import com.course.registration.exception.DuplicateRegistrationException;
import com.course.registration.exception.InvalidDropException;
import com.course.registration.exception.PrerequisiteNotMetException;
import com.course.registration.exception.ResourceNotFoundException;
import com.course.registration.model.Course;
import com.course.registration.model.Degree;
import com.course.registration.model.Prerequisite;
import com.course.registration.model.Registration;
import com.course.registration.model.RegistrationStatus;
import com.course.registration.model.User;
import com.course.registration.repository.CourseRepository;
import com.course.registration.repository.RegistrationRepository;
import com.course.registration.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CourseRegistrationServiceUnitTest {

    @Mock
    private CourseRepository courseRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private RegistrationRepository registrationRepository;

    private CourseRegistrationService service;

    @BeforeEach
    void setUp() {
        service = new CourseRegistrationService(
                courseRepository,
                userRepository,
                registrationRepository,
                new PrerequisiteValidator()
        );
    }

    private Course courseWithEnrolled(int enrolledCount, long nextWaitlistSeq) {
        return Course.builder()
                .id(1L)
                .code("CS-501")
                .title("Distributed Systems")
                .seatCapacity(10)
                .enrolledCount(enrolledCount)
                .nextWaitlistSeq(nextWaitlistSeq)
                .prerequisite(Prerequisite.defaultCsPrerequisite())
                .version(0L)
                .build();
    }

    private User eligibleUser(Long id) {
        return User.builder()
                .id(id)
                .fullName("Student " + id)
                .email("student" + id + "@university.edu")
                .age(21)
                .degree(Degree.BACHELOR)
                .specialization("Computer Science")
                .build();
    }

    @Test
    void enrollsUserWhenSeatCapacityIsAvailable() {
        Course course = courseWithEnrolled(9, 0L);
        User user = eligibleUser(10L);

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.findById(10L)).thenReturn(Optional.of(user));
        when(registrationRepository.findActiveByCourseIdAndUserId(1L, 10L)).thenReturn(Optional.empty());
        when(courseRepository.saveAndFlush(any(Course.class))).thenAnswer(inv -> inv.getArgument(0));
        when(registrationRepository.saveAndFlush(any(Registration.class))).thenAnswer(inv -> {
            Registration r = inv.getArgument(0);
            r.setId(100L);
            return r;
        });

        RegistrationResponse response = service.registerUser(1L, 10L);

        assertThat(response.status()).isEqualTo(RegistrationStatus.ENROLLED);
        assertThat(response.enrolledCount()).isEqualTo(10);
        assertThat(response.seatCapacity()).isEqualTo(10);
        assertThat(response.waitlistPosition()).isNull();
    }

    @Test
    void waitlistsUserWhenCourseIsAtFullCapacity() {
        Course course = courseWithEnrolled(10, 0L);
        User user = eligibleUser(11L);

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.findById(11L)).thenReturn(Optional.of(user));
        when(registrationRepository.findActiveByCourseIdAndUserId(1L, 11L)).thenReturn(Optional.empty());
        when(courseRepository.saveAndFlush(any(Course.class))).thenAnswer(inv -> inv.getArgument(0));
        when(registrationRepository.saveAndFlush(any(Registration.class))).thenAnswer(inv -> {
            Registration r = inv.getArgument(0);
            r.setId(101L);
            return r;
        });
        when(registrationRepository.countByCourseIdAndStatusAndWaitlistSeqLessThanEqual(
                1L, RegistrationStatus.WAITLISTED, 1L)).thenReturn(1L);

        RegistrationResponse response = service.registerUser(1L, 11L);

        assertThat(response.status()).isEqualTo(RegistrationStatus.WAITLISTED);
        assertThat(response.enrolledCount()).isEqualTo(10);
        assertThat(response.waitlistPosition()).isEqualTo(1L);
    }

    @Test
    void rejectsDuplicateRegistrationForEnrolledOrWaitlistedUser() {
        Course course = courseWithEnrolled(5, 0L);
        User user = eligibleUser(1L);
        Registration existing = Registration.enrolled(course, user, Instant.now());

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(registrationRepository.findActiveByCourseIdAndUserId(1L, 1L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.registerUser(1L, 1L))
                .isInstanceOf(DuplicateRegistrationException.class)
                .hasMessageContaining("already ENROLLED");
    }

    @Test
    void rejectsRegistrationWhenPrerequisitesFail() {
        Course course = courseWithEnrolled(0, 0L);
        User ineligible = User.builder()
                .id(99L)
                .fullName("Too Young")
                .email("young@university.edu")
                .age(19)
                .degree(Degree.BACHELOR)
                .specialization("Computer Science")
                .build();

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.findById(99L)).thenReturn(Optional.of(ineligible));

        assertThatThrownBy(() -> service.registerUser(1L, 99L))
                .isInstanceOf(PrerequisiteNotMetException.class)
                .hasMessageContaining("Age must be greater than 19");
    }

    @Test
    void promotesNextWaitlistedUserOnEnrolledDrop() {
        Course course = courseWithEnrolled(10, 2L);
        User enrolledUser = eligibleUser(1L);
        User waitlistedFirst = eligibleUser(11L);
        Registration enrolledReg = Registration.enrolled(course, enrolledUser, Instant.now());
        enrolledReg.setId(50L);
        Registration waitlistedReg = Registration.waitlisted(course, waitlistedFirst, 1L, Instant.now());
        waitlistedReg.setId(60L);

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.existsById(1L)).thenReturn(true);
        when(registrationRepository.findActiveByCourseIdAndUserId(1L, 1L)).thenReturn(Optional.of(enrolledReg));
        when(registrationRepository.findFirstByCourseIdAndStatusOrderByWaitlistSeqAsc(
                1L, RegistrationStatus.WAITLISTED)).thenReturn(Optional.of(waitlistedReg));
        when(registrationRepository.saveAndFlush(any(Registration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(courseRepository.saveAndFlush(any(Course.class))).thenAnswer(inv -> inv.getArgument(0));

        DropResponse response = service.dropUser(1L, 1L);

        assertThat(response.status()).isEqualTo(RegistrationStatus.DROPPED);
        assertThat(response.enrolledCount()).isEqualTo(10);
        assertThat(response.promotedUserId()).isEqualTo(11L);
        assertThat(waitlistedReg.getStatus()).isEqualTo(RegistrationStatus.ENROLLED);
        verify(registrationRepository).saveAndFlush(eq(waitlistedReg));
    }

    @Test
    void throwsNotFoundForInvalidDropWhenUserNeverRegistered() {
        Course course = courseWithEnrolled(2, 0L);

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.existsById(77L)).thenReturn(true);
        when(registrationRepository.findActiveByCourseIdAndUserId(1L, 77L)).thenReturn(Optional.empty());
        when(registrationRepository.existsByCourseIdAndUserIdAndStatus(1L, 77L, RegistrationStatus.DROPPED))
                .thenReturn(false);

        assertThatThrownBy(() -> service.dropUser(1L, 77L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("No active registration");
    }

    @Test
    void throwsInvalidDropOnRepeatedDrop() {
        Course course = courseWithEnrolled(2, 0L);

        when(courseRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(course));
        when(userRepository.existsById(5L)).thenReturn(true);
        when(registrationRepository.findActiveByCourseIdAndUserId(1L, 5L)).thenReturn(Optional.empty());
        when(registrationRepository.existsByCourseIdAndUserIdAndStatus(1L, 5L, RegistrationStatus.DROPPED))
                .thenReturn(true);

        assertThatThrownBy(() -> service.dropUser(1L, 5L))
                .isInstanceOf(InvalidDropException.class)
                .hasMessageContaining("already dropped");
    }
}
