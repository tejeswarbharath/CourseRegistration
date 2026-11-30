package com.course.registration.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Course entity acting as the pessimistic lock root for seat capacity and FIFO waitlist ordering.
 */
@Entity
@Table(name = "courses")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Course {

    public static final int DEFAULT_SEAT_CAPACITY = 10;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, unique = true, length = 40)
    private String code;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "seat_capacity", nullable = false)
    @Builder.Default
    private int seatCapacity = DEFAULT_SEAT_CAPACITY;

    @Column(name = "enrolled_count", nullable = false)
    @Builder.Default
    private int enrolledCount = 0;

    /**
     * Monotonically increasing sequence per course allocated under the Course row lock,
     * guaranteeing deterministic FIFO waitlist ordering equal to commit order.
     */
    @Column(name = "next_waitlist_seq", nullable = false)
    @Builder.Default
    private long nextWaitlistSeq = 0L;

    @Embedded
    @Builder.Default
    private Prerequisite prerequisite = Prerequisite.defaultCsPrerequisite();

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    public boolean hasAvailableSeat() {
        return enrolledCount < seatCapacity;
    }

    public void incrementEnrolledCount() {
        if (enrolledCount >= seatCapacity) {
            throw new IllegalStateException("Cannot exceed course seat capacity of " + seatCapacity);
        }
        enrolledCount++;
    }

    public void decrementEnrolledCount() {
        if (enrolledCount <= 0) {
            throw new IllegalStateException("Enrolled count cannot be negative");
        }
        enrolledCount--;
    }

    public long allocateNextWaitlistSeq() {
        nextWaitlistSeq++;
        return nextWaitlistSeq;
    }
}
