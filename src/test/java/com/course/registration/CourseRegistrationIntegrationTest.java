package com.course.registration;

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
import com.course.registration.service.CourseRegistrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class CourseRegistrationIntegrationTest {

    @Autowired
    private CourseRegistrationService registrationService;

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    private Course course;

    @BeforeEach
    void setUp() {
        registrationRepository.deleteAll();
        courseRepository.deleteAll();
        userRepository.deleteAll();

        course = courseRepository.save(Course.builder()
                .code("CS-501")
                .title("Distributed Systems")
                .seatCapacity(10)
                .enrolledCount(0)
                .nextWaitlistSeq(0L)
                .prerequisite(Prerequisite.defaultCsPrerequisite())
                .build());
    }

    private List<User> createEligibleUsers(int count) {
        List<User> users = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            users.add(userRepository.save(User.builder()
                    .fullName("Eligible User " + i)
                    .email("eligible" + i + "@university.edu")
                    .age(20 + (i % 6))
                    .degree(i % 2 == 0 ? Degree.MASTER : Degree.BACHELOR)
                    .specialization("Computer Science")
                    .build()));
        }
        return users;
    }

    @Test
    void verifiesAvailableAndFullSeatCapacityAndFifoWaitlist() {
        List<User> users = createEligibleUsers(13);

        // First 10 seats enroll directly
        for (int i = 0; i < 10; i++) {
            RegistrationResponse resp = registrationService.registerUser(course.getId(), users.get(i).getId());
            assertThat(resp.status()).isEqualTo(RegistrationStatus.ENROLLED);
            assertThat(resp.enrolledCount()).isEqualTo(i + 1);
            assertThat(resp.waitlistPosition()).isNull();
        }

        // Users 11, 12, 13 exceed 10-seat capacity and enter FIFO waitlist
        for (int i = 10; i < 13; i++) {
            RegistrationResponse resp = registrationService.registerUser(course.getId(), users.get(i).getId());
            assertThat(resp.status()).isEqualTo(RegistrationStatus.WAITLISTED);
            assertThat(resp.enrolledCount()).isEqualTo(10);
            assertThat(resp.waitlistPosition()).isEqualTo((long) (i - 9));
        }

        Course updated = courseRepository.findById(course.getId()).orElseThrow();
        assertThat(updated.getEnrolledCount()).isEqualTo(10);
        assertThat(registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.ENROLLED))
                .isEqualTo(10L);
        assertThat(registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.WAITLISTED))
                .isEqualTo(3L);
    }

    @Test
    void verifiesFifoPromotionWhenEnrolledUserDropsAndCountReductionWhenWaitlistEmpty() {
        List<User> users = createEligibleUsers(13);
        for (User user : users) {
            registrationService.registerUser(course.getId(), user.getId());
        }

        User w1 = users.get(10);
        User w2 = users.get(11);
        User w3 = users.get(12);

        // Drop enrolled user 0 -> promotes W1 (first in FIFO queue)
        DropResponse drop1 = registrationService.dropUser(course.getId(), users.get(0).getId());
        assertThat(drop1.promotedUserId()).isEqualTo(w1.getId());
        assertThat(drop1.enrolledCount()).isEqualTo(10);

        // Waitlisted user W2 drops while still waitlisted -> removed from queue without altering enrolledCount
        DropResponse dropW2 = registrationService.dropUser(course.getId(), w2.getId());
        assertThat(dropW2.promotedUserId()).isNull();
        assertThat(dropW2.enrolledCount()).isEqualTo(10);

        // Drop enrolled user 1 -> promotes W3 (skipping dropped W2)
        DropResponse drop2 = registrationService.dropUser(course.getId(), users.get(1).getId());
        assertThat(drop2.promotedUserId()).isEqualTo(w3.getId());
        assertThat(drop2.enrolledCount()).isEqualTo(10);

        // Now waitlist is empty; dropping enrolled user 2 reduces enrolledCount to 9
        DropResponse drop3 = registrationService.dropUser(course.getId(), users.get(2).getId());
        assertThat(drop3.promotedUserId()).isNull();
        assertThat(drop3.enrolledCount()).isEqualTo(9);

        Course updated = courseRepository.findById(course.getId()).orElseThrow();
        assertThat(updated.getEnrolledCount()).isEqualTo(9);
        assertThat(registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.WAITLISTED))
                .isEqualTo(0L);
    }

    @Test
    void blocksDuplicateRegistrationsAndAllowsReRegistrationAfterDrop() {
        List<User> users = createEligibleUsers(2);
        User user = users.get(0);

        registrationService.registerUser(course.getId(), user.getId());

        assertThatThrownBy(() -> registrationService.registerUser(course.getId(), user.getId()))
                .isInstanceOf(DuplicateRegistrationException.class);

        registrationService.dropUser(course.getId(), user.getId());

        // Re-registering after an explicit drop should succeed cleanly
        RegistrationResponse reEnrolled = registrationService.registerUser(course.getId(), user.getId());
        assertThat(reEnrolled.status()).isEqualTo(RegistrationStatus.ENROLLED);
        assertThat(reEnrolled.enrolledCount()).isEqualTo(1);
    }

    @Test
    void rejectsUsersFailingPrerequisitesWithoutConsumingSeats() {
        User age19 = userRepository.save(User.builder()
                .fullName("Age 19")
                .email("age19@university.edu")
                .age(19)
                .degree(Degree.BACHELOR)
                .specialization("Computer Science")
                .build());
        User wrongDegree = userRepository.save(User.builder()
                .fullName("Wrong Degree")
                .email("phd@university.edu")
                .age(25)
                .degree(Degree.PHD)
                .specialization("Computer Science")
                .build());
        User wrongSpec = userRepository.save(User.builder()
                .fullName("Wrong Spec")
                .email("physics@university.edu")
                .age(22)
                .degree(Degree.MASTER)
                .specialization("Physics")
                .build());

        assertThatThrownBy(() -> registrationService.registerUser(course.getId(), age19.getId()))
                .isInstanceOf(PrerequisiteNotMetException.class);
        assertThatThrownBy(() -> registrationService.registerUser(course.getId(), wrongDegree.getId()))
                .isInstanceOf(PrerequisiteNotMetException.class);
        assertThatThrownBy(() -> registrationService.registerUser(course.getId(), wrongSpec.getId()))
                .isInstanceOf(PrerequisiteNotMetException.class);

        Course updated = courseRepository.findById(course.getId()).orElseThrow();
        assertThat(updated.getEnrolledCount()).isEqualTo(0);
    }

    @Test
    void handlesInvalidAndRepeatedDrops() {
        List<User> users = createEligibleUsers(2);
        User enrolled = users.get(0);
        User unregistered = users.get(1);

        registrationService.registerUser(course.getId(), enrolled.getId());
        registrationService.dropUser(course.getId(), enrolled.getId());

        // Repeated drop
        assertThatThrownBy(() -> registrationService.dropUser(course.getId(), enrolled.getId()))
                .isInstanceOf(InvalidDropException.class)
                .hasMessageContaining("already dropped");

        // Never registered
        assertThatThrownBy(() -> registrationService.dropUser(course.getId(), unregistered.getId()))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("No active registration");

        // Nonexistent user
        assertThatThrownBy(() -> registrationService.dropUser(course.getId(), 999999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
