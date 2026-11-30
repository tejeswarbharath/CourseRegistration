package com.course.registration.repository;

import com.course.registration.model.Registration;
import com.course.registration.model.RegistrationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RegistrationRepository extends JpaRepository<Registration, Long> {

    @Query("SELECT r FROM Registration r WHERE r.course.id = :courseId AND r.user.id = :userId AND r.activeMarker = true")
    Optional<Registration> findActiveByCourseIdAndUserId(@Param("courseId") Long courseId, @Param("userId") Long userId);

    boolean existsByCourseIdAndUserIdAndStatus(Long courseId, Long userId, RegistrationStatus status);

    /**
     * Fetches the next FIFO candidate from the waitlist (lowest waitlist_seq).
     */
    Optional<Registration> findFirstByCourseIdAndStatusOrderByWaitlistSeqAsc(Long courseId, RegistrationStatus status);

    long countByCourseIdAndStatusAndWaitlistSeqLessThanEqual(Long courseId, RegistrationStatus status, Long waitlistSeq);

    long countByCourseIdAndStatus(Long courseId, RegistrationStatus status);

    List<Registration> findByCourseIdAndStatusOrderByWaitlistSeqAsc(Long courseId, RegistrationStatus status);

    List<Registration> findByCourseIdAndUserIdOrderByRegisteredAtAsc(Long courseId, Long userId);
}
