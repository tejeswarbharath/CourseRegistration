package com.course.registration.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Persisted course registration record supporting ENROLLED, WAITLISTED, and DROPPED states.
 * Active uniqueness is enforced at the DB level via (course_id, user_id, active_marker).
 */
@Entity
@Table(
        name = "registrations",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_registration_active_user_course",
                        columnNames = {"course_id", "user_id", "active_marker"}
                )
        },
        indexes = {
                @Index(
                        name = "idx_registration_waitlist_fifo",
                        columnList = "course_id, status, waitlist_seq"
                ),
                @Index(
                        name = "idx_registration_course_user",
                        columnList = "course_id, user_id"
                )
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Registration {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "course_id", nullable = false, foreignKey = @ForeignKey(name = "fk_registration_course"))
    private Course course;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, foreignKey = @ForeignKey(name = "fk_registration_user"))
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RegistrationStatus status;

    /**
     * Strictly positive FIFO ticket assigned while WAITLISTED; null when ENROLLED or DROPPED.
     */
    @Column(name = "waitlist_seq")
    private Long waitlistSeq;

    /**
     * Set to TRUE for active entries (ENROLLED or WAITLISTED) and NULL for DROPPED.
     * SQL unique constraint treats NULLs as distinct, preventing duplicate active entries
     * while preserving historical DROPPED records.
     */
    @Column(name = "active_marker")
    private Boolean activeMarker;

    @Column(name = "registered_at", nullable = false, updatable = false)
    private Instant registeredAt;

    @Column(name = "waitlisted_at")
    private Instant waitlistedAt;

    @Column(name = "promoted_at")
    private Instant promotedAt;

    @Column(name = "dropped_at")
    private Instant droppedAt;

    @PrePersist
    void onCreate() {
        if (registeredAt == null) {
            registeredAt = Instant.now();
        }
    }

    public static Registration enrolled(Course course, User user, Instant now) {
        return Registration.builder()
                .course(course)
                .user(user)
                .status(RegistrationStatus.ENROLLED)
                .activeMarker(Boolean.TRUE)
                .registeredAt(now)
                .build();
    }

    public static Registration waitlisted(Course course, User user, long waitlistSeq, Instant now) {
        return Registration.builder()
                .course(course)
                .user(user)
                .status(RegistrationStatus.WAITLISTED)
                .waitlistSeq(waitlistSeq)
                .activeMarker(Boolean.TRUE)
                .registeredAt(now)
                .waitlistedAt(now)
                .build();
    }

    public void promoteToEnrolled(Instant now) {
        if (status != RegistrationStatus.WAITLISTED) {
            throw new IllegalStateException("Only waitlisted registrations can be promoted");
        }
        this.status = RegistrationStatus.ENROLLED;
        this.waitlistSeq = null;
        this.promotedAt = now;
    }

    public void markDropped(Instant now) {
        if (status == RegistrationStatus.DROPPED) {
            throw new IllegalStateException("Registration is already dropped");
        }
        this.status = RegistrationStatus.DROPPED;
        this.waitlistSeq = null;
        this.activeMarker = null;
        this.droppedAt = now;
    }
}
