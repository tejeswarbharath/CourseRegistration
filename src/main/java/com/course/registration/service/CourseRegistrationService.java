package com.course.registration.service;

import com.course.registration.dto.DropResponse;
import com.course.registration.dto.RegistrationResponse;
import com.course.registration.exception.DuplicateRegistrationException;
import com.course.registration.exception.InvalidDropException;
import com.course.registration.exception.ResourceNotFoundException;
import com.course.registration.model.Course;
import com.course.registration.model.Registration;
import com.course.registration.model.RegistrationStatus;
import com.course.registration.model.User;
import com.course.registration.repository.CourseRepository;
import com.course.registration.repository.RegistrationRepository;
import com.course.registration.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * Transactional course registration service enforcing prerequisite validation,
 * duplicate prevention, bounded seat capacity, and FIFO waitlist promotion
 * using database-level pessimistic row locking on the Course aggregate root.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CourseRegistrationService {

    private final CourseRepository courseRepository;
    private final UserRepository userRepository;
    private final RegistrationRepository registrationRepository;
    private final PrerequisiteValidator prerequisiteValidator;

    /**
     * Registers a user for a course.
     * Enrolls the user if seats are available; otherwise pushes them onto the FIFO waitlist.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RegistrationResponse registerUser(Long courseId, Long userId) {
        // Lock the Course row first (consistent lock ordering prevents deadlocks across instances)
        Course course = courseRepository.findByIdForUpdate(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Course not found with id: " + courseId));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        prerequisiteValidator.validate(course, user);

        Optional<Registration> existingActive = registrationRepository.findActiveByCourseIdAndUserId(courseId, userId);
        if (existingActive.isPresent()) {
            throw new DuplicateRegistrationException(
                    "User " + userId + " is already " + existingActive.get().getStatus()
                            + " for course " + course.getCode()
            );
        }

        Instant now = Instant.now();
        Registration registration;
        Long waitlistPosition = null;
        String message;

        if (course.hasAvailableSeat()) {
            course.incrementEnrolledCount();
            registration = Registration.enrolled(course, user, now);
            message = "User enrolled successfully";
        } else {
            long seq = course.allocateNextWaitlistSeq();
            registration = Registration.waitlisted(course, user, seq, now);
            message = "Course is full; user added to FIFO waitlist";
        }

        try {
            courseRepository.saveAndFlush(course);
            registration = registrationRepository.saveAndFlush(registration);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateRegistrationException(
                    "User " + userId + " already has an active registration for course " + course.getCode()
            );
        }

        if (registration.getStatus() == RegistrationStatus.WAITLISTED) {
            waitlistPosition = registrationRepository.countByCourseIdAndStatusAndWaitlistSeqLessThanEqual(
                    courseId, RegistrationStatus.WAITLISTED, registration.getWaitlistSeq()
            );
        }

        log.info("Registration completed: courseId={}, userId={}, status={}, enrolledCount={}/{}",
                courseId, userId, registration.getStatus(), course.getEnrolledCount(), course.getSeatCapacity());

        return new RegistrationResponse(
                registration.getId(),
                course.getId(),
                course.getCode(),
                user.getId(),
                user.getEmail(),
                registration.getStatus(),
                course.getSeatCapacity(),
                course.getEnrolledCount(),
                waitlistPosition,
                message,
                now
        );
    }

    /**
     * Drops a user from a course. If an enrolled seat opens up, immediately promotes
     * the head of the FIFO waitlist queue to ENROLLED within the same atomic transaction.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DropResponse dropUser(Long courseId, Long userId) {
        Course course = courseRepository.findByIdForUpdate(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Course not found with id: " + courseId));

        if (!userRepository.existsById(userId)) {
            throw new ResourceNotFoundException("User not found with id: " + userId);
        }

        Optional<Registration> activeOpt = registrationRepository.findActiveByCourseIdAndUserId(courseId, userId);
        if (activeOpt.isEmpty()) {
            if (registrationRepository.existsByCourseIdAndUserIdAndStatus(courseId, userId, RegistrationStatus.DROPPED)) {
                throw new InvalidDropException(
                        "User " + userId + " has already dropped course " + course.getCode()
                );
            }
            throw new ResourceNotFoundException(
                    "No active registration found for user " + userId + " in course " + course.getCode()
            );
        }

        Instant now = Instant.now();
        Registration target = activeOpt.get();
        RegistrationStatus previousStatus = target.getStatus();

        target.markDropped(now);
        registrationRepository.saveAndFlush(target);

        Long promotedUserId = null;
        String promotedUserEmail = null;

        if (previousStatus == RegistrationStatus.ENROLLED) {
            course.decrementEnrolledCount();

            if (course.hasAvailableSeat()) {
                Optional<Registration> nextInQueue = registrationRepository
                        .findFirstByCourseIdAndStatusOrderByWaitlistSeqAsc(courseId, RegistrationStatus.WAITLISTED);

                if (nextInQueue.isPresent()) {
                    Registration promoted = nextInQueue.get();
                    promoted.promoteToEnrolled(now);
                    course.incrementEnrolledCount();
                    registrationRepository.saveAndFlush(promoted);

                    promotedUserId = promoted.getUser().getId();
                    promotedUserEmail = promoted.getUser().getEmail();
                    log.info("Promoted waitlisted user {} (FIFO) to ENROLLED in course {}",
                            promotedUserId, course.getCode());
                }
            }
        }

        courseRepository.saveAndFlush(course);

        String message = promotedUserId != null
                ? "User dropped from course and waitlisted user " + promotedUserId + " was promoted via FIFO"
                : "User dropped from course";

        return new DropResponse(
                target.getId(),
                course.getId(),
                course.getCode(),
                userId,
                RegistrationStatus.DROPPED,
                course.getSeatCapacity(),
                course.getEnrolledCount(),
                promotedUserId,
                promotedUserEmail,
                message,
                now
        );
    }
}
