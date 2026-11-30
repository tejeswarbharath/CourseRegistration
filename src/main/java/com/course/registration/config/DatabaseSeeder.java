package com.course.registration.config;

import com.course.registration.model.Course;
import com.course.registration.model.Degree;
import com.course.registration.model.Prerequisite;
import com.course.registration.model.User;
import com.course.registration.repository.CourseRepository;
import com.course.registration.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Seeds initial course and user records into PostgreSQL when running in non-test environments.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class DatabaseSeeder implements ApplicationRunner {

    private final CourseRepository courseRepository;
    private final UserRepository userRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (courseRepository.count() == 0) {
            Course course = Course.builder()
                    .code("CS-501")
                    .title("Distributed Systems and Concurrency")
                    .seatCapacity(Course.DEFAULT_SEAT_CAPACITY)
                    .enrolledCount(0)
                    .nextWaitlistSeq(0L)
                    .prerequisite(Prerequisite.defaultCsPrerequisite())
                    .build();
            courseRepository.save(course);
            log.info("Seeded default course {} with seat capacity {}", course.getCode(), course.getSeatCapacity());
        }

        if (userRepository.count() == 0) {
            List<User> seedUsers = new ArrayList<>();
            for (int i = 1; i <= 12; i++) {
                seedUsers.add(User.builder()
                        .fullName("CS Student " + i)
                        .email("student" + i + "@university.edu")
                        .age(20 + (i % 5))
                        .degree(i % 2 == 0 ? Degree.MASTER : Degree.BACHELOR)
                        .specialization("Computer Science")
                        .build());
            }
            // Ineligible sample profiles for prerequisite verification
            seedUsers.add(User.builder()
                    .fullName("Underage Applicant")
                    .email("underage@university.edu")
                    .age(19)
                    .degree(Degree.BACHELOR)
                    .specialization("Computer Science")
                    .build());
            seedUsers.add(User.builder()
                    .fullName("Wrong Degree Applicant")
                    .email("diploma@university.edu")
                    .age(24)
                    .degree(Degree.ASSOCIATE)
                    .specialization("Computer Science")
                    .build());
            seedUsers.add(User.builder()
                    .fullName("Wrong Specialization Applicant")
                    .email("math@university.edu")
                    .age(23)
                    .degree(Degree.MASTER)
                    .specialization("Mathematics")
                    .build());

            userRepository.saveAll(seedUsers);
            log.info("Seeded {} sample user records into database", seedUsers.size());
        }
    }
}
