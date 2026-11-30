package com.course.registration.service;

import com.course.registration.exception.PrerequisiteNotMetException;
import com.course.registration.model.Course;
import com.course.registration.model.Prerequisite;
import com.course.registration.model.User;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Evaluates course prerequisite rules against a user's persisted profile.
 */
@Component
public class PrerequisiteValidator {

    public void validate(Course course, User user) {
        Prerequisite prerequisite = course.getPrerequisite();
        if (prerequisite == null) {
            return;
        }
        List<String> violations = prerequisite.evaluateViolations(user);
        if (!violations.isEmpty()) {
            throw new PrerequisiteNotMetException(
                    "User " + user.getId() + " does not meet prerequisites for course " + course.getCode()
                            + ": " + String.join("; ", violations),
                    violations
            );
        }
    }
}
