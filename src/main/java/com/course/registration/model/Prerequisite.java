package com.course.registration.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Course eligibility rules evaluated before a user can enroll or join the waitlist.
 */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Prerequisite {

    public static final int DEFAULT_MIN_AGE_EXCLUSIVE = 19;
    public static final String DEFAULT_ALLOWED_DEGREES = "BACHELOR,MASTER";
    public static final String DEFAULT_SPECIALIZATION = "Computer Science";

    @Column(name = "prereq_min_age_exclusive", nullable = false)
    @Builder.Default
    private int minAgeExclusive = DEFAULT_MIN_AGE_EXCLUSIVE;

    @Column(name = "prereq_allowed_degrees", nullable = false, length = 100)
    @Builder.Default
    private String allowedDegrees = DEFAULT_ALLOWED_DEGREES;

    @Column(name = "prereq_specialization", nullable = false, length = 100)
    @Builder.Default
    private String requiredSpecialization = DEFAULT_SPECIALIZATION;

    public static Prerequisite defaultCsPrerequisite() {
        return Prerequisite.builder().build();
    }

    public Set<Degree> getAllowedDegreeSet() {
        if (allowedDegrees == null || allowedDegrees.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(allowedDegrees.split(","))
                .map(String::trim)
                .filter(token -> !token.isEmpty())
                .map(String::toUpperCase)
                .map(Degree::valueOf)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Evaluates all prerequisite attributes against the user profile and returns
     * human-readable failure reasons (empty list if eligible).
     */
    public List<String> evaluateViolations(User user) {
        List<String> violations = new ArrayList<>();
        if (user == null) {
            violations.add("User profile is required");
            return violations;
        }
        if (user.getAge() == null || user.getAge() <= minAgeExclusive) {
            violations.add("Age must be greater than " + minAgeExclusive + " (actual: " + user.getAge() + ")");
        }
        Set<Degree> allowed = getAllowedDegreeSet();
        if (user.getDegree() == null || !allowed.contains(user.getDegree())) {
            violations.add("Degree must be one of " + allowed + " (actual: " + user.getDegree() + ")");
        }
        String userSpec = user.getSpecialization() == null ? "" : user.getSpecialization().trim();
        String expectedSpec = requiredSpecialization == null ? "" : requiredSpecialization.trim();
        if (userSpec.isEmpty() || !userSpec.equalsIgnoreCase(expectedSpec)) {
            violations.add("Specialization must be '" + expectedSpec + "' (actual: '" + userSpec + "')");
        }
        return violations;
    }
}
