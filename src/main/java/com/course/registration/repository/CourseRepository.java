package com.course.registration.repository;

import com.course.registration.model.Course;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CourseRepository extends JpaRepository<Course, Long> {

    /**
     * Acquires a database row-level exclusive lock (SELECT ... FOR UPDATE) on the course
     * to serialize concurrent enrollments, drops, and FIFO waitlist promotions across nodes.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000")})
    @Query("SELECT c FROM Course c WHERE c.id = :courseId")
    Optional<Course> findByIdForUpdate(@Param("courseId") Long courseId);

    Optional<Course> findByCodeIgnoreCase(String code);
}
