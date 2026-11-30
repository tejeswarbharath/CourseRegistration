package com.course.registration.service;

import com.course.registration.exception.PrerequisiteNotMetException;
import com.course.registration.model.Course;
import com.course.registration.model.Degree;
import com.course.registration.model.Prerequisite;
import com.course.registration.model.User;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrerequisiteValidatorTest {

    private final PrerequisiteValidator validator = new PrerequisiteValidator();

    private Course csCourse() {
        return Course.builder()
                .id(1L)
                .code("CS-501")
                .title("Distributed Systems")
                .prerequisite(Prerequisite.defaultCsPrerequisite())
                .build();
    }

    @Test
    void passesWhenUserMeetsAgeDegreeAndSpecialization() {
        User bachelorUser = User.builder()
                .id(1L)
                .age(20)
                .degree(Degree.BACHELOR)
                .specialization("computer science")
                .build();

        User masterUser = User.builder()
                .id(2L)
                .age(25)
                .degree(Degree.MASTER)
                .specialization("Computer Science")
                .build();

        assertThatCode(() -> validator.validate(csCourse(), bachelorUser)).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(csCourse(), masterUser)).doesNotThrowAnyException();
    }

    @Test
    void failsWhenAgeIsNotStrictlyGreaterThan19() {
        User boundaryUser = User.builder()
                .id(3L)
                .age(19)
                .degree(Degree.BACHELOR)
                .specialization("Computer Science")
                .build();

        assertThatThrownBy(() -> validator.validate(csCourse(), boundaryUser))
                .isInstanceOf(PrerequisiteNotMetException.class)
                .satisfies(ex -> {
                    PrerequisiteNotMetException pex = (PrerequisiteNotMetException) ex;
                    assertThat(pex.getViolations()).hasSize(1);
                    assertThat(pex.getViolations().get(0)).contains("Age must be greater than 19");
                });
    }

    @Test
    void failsWhenDegreeIsNotBachelorOrMaster() {
        User associateUser = User.builder()
                .id(4L)
                .age(22)
                .degree(Degree.ASSOCIATE)
                .specialization("Computer Science")
                .build();

        User phdUser = User.builder()
                .id(5L)
                .age(28)
                .degree(Degree.PHD)
                .specialization("Computer Science")
                .build();

        assertThatThrownBy(() -> validator.validate(csCourse(), associateUser))
                .isInstanceOf(PrerequisiteNotMetException.class)
                .hasMessageContaining("Degree must be one of");

        assertThatThrownBy(() -> validator.validate(csCourse(), phdUser))
                .isInstanceOf(PrerequisiteNotMetException.class)
                .hasMessageContaining("Degree must be one of");
    }

    @Test
    void failsWhenSpecializationIsNotComputerScience() {
        User mathUser = User.builder()
                .id(6L)
                .age(22)
                .degree(Degree.MASTER)
                .specialization("Mathematics")
                .build();

        assertThatThrownBy(() -> validator.validate(csCourse(), mathUser))
                .isInstanceOf(PrerequisiteNotMetException.class)
                .hasMessageContaining("Specialization must be 'Computer Science'");
    }

    @Test
    void reportsAllMultipleViolationsTogether() {
        User ineligibleUser = User.builder()
                .id(7L)
                .age(18)
                .degree(Degree.HIGH_SCHOOL)
                .specialization("Biology")
                .build();

        assertThatThrownBy(() -> validator.validate(csCourse(), ineligibleUser))
                .isInstanceOf(PrerequisiteNotMetException.class)
                .satisfies(ex -> {
                    PrerequisiteNotMetException pex = (PrerequisiteNotMetException) ex;
                    assertThat(pex.getViolations()).hasSize(3);
                });
    }
}
