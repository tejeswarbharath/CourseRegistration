package com.course.registration.exception;

import lombok.Getter;

import java.util.List;

@Getter
public class PrerequisiteNotMetException extends RuntimeException {

    private final List<String> violations;

    public PrerequisiteNotMetException(String message, List<String> violations) {
        super(message);
        this.violations = List.copyOf(violations);
    }
}
