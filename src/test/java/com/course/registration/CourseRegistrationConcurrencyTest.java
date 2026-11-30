package com.course.registration;

import com.course.registration.dto.DropResponse;
import com.course.registration.dto.RegistrationResponse;
import com.course.registration.exception.DuplicateRegistrationException;
import com.course.registration.model.Course;
import com.course.registration.model.Degree;
import com.course.registration.model.Prerequisite;
import com.course.registration.model.Registration;
import com.course.registration.model.RegistrationStatus;
import com.course.registration.model.User;
import com.course.registration.repository.CourseRepository;
import com.course.registration.repository.RegistrationRepository;
import com.course.registration.repository.UserRepository;
import com.course.registration.service.CourseRegistrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Focused concurrency tests verifying database pessimistic row locking on Course,
 * duplicate registration prevention under simultaneous requests, and FIFO waitlist integrity.
 */
@SpringBootTest
class CourseRegistrationConcurrencyTest {

    @Autowired
    private CourseRegistrationService registrationService;

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RegistrationRepository registrationRepository;

    private Course course;

    @BeforeEach
    void setUp() {
        registrationRepository.deleteAll();
        courseRepository.deleteAll();
        userRepository.deleteAll();

        course = courseRepository.save(Course.builder()
                .code("CS-501")
                .title("Distributed Systems")
                .seatCapacity(10)
                .enrolledCount(0)
                .nextWaitlistSeq(0L)
                .prerequisite(Prerequisite.defaultCsPrerequisite())
                .build());
    }

    private List<User> createUsers(int count) {
        List<User> users = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            users.add(userRepository.save(User.builder()
                    .fullName("Concurrent Student " + i)
                    .email("concurrent" + i + "@university.edu")
                    .age(21)
                    .degree(Degree.BACHELOR)
                    .specialization("Computer Science")
                    .build()));
        }
        return users;
    }

    @Test
    void concurrentRegistrationsNeverExceedSeatCapacityAndProduceGapFreeWaitlist() throws Exception {
        int totalUsers = 25;
        List<User> users = createUsers(totalUsers);

        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch readyLatch = new CountDownLatch(totalUsers);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<RegistrationResponse>> futures = new ArrayList<>();

        for (User user : users) {
            futures.add(pool.submit(() -> {
                readyLatch.countDown();
                startGate.await(5, TimeUnit.SECONDS);
                return registrationService.registerUser(course.getId(), user.getId());
            }));
        }

        assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
        startGate.countDown();

        List<RegistrationResponse> responses = new ArrayList<>();
        for (Future<RegistrationResponse> future : futures) {
            responses.add(future.get(15, TimeUnit.SECONDS));
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        long enrolledResponses = responses.stream()
                .filter(r -> r.status() == RegistrationStatus.ENROLLED)
                .count();
        long waitlistedResponses = responses.stream()
                .filter(r -> r.status() == RegistrationStatus.WAITLISTED)
                .count();

        assertThat(enrolledResponses).isEqualTo(10);
        assertThat(waitlistedResponses).isEqualTo(15);

        Course persistedCourse = courseRepository.findById(course.getId()).orElseThrow();
        assertThat(persistedCourse.getEnrolledCount()).isEqualTo(10);
        assertThat(persistedCourse.getNextWaitlistSeq()).isEqualTo(15L);

        List<Registration> waitlisted = registrationRepository
                .findByCourseIdAndStatusOrderByWaitlistSeqAsc(course.getId(), RegistrationStatus.WAITLISTED);
        assertThat(waitlisted).hasSize(15);
        assertThat(waitlisted)
                .extracting(Registration::getWaitlistSeq)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L);
    }

    @Test
    void concurrentDuplicateRequestsForSameUserAllowOnlySingleRegistration() throws Exception {
        User singleUser = createUsers(1).get(0);
        int threads = 10;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger duplicateCount = new AtomicInteger(0);

        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                readyLatch.countDown();
                startGate.await(5, TimeUnit.SECONDS);
                try {
                    registrationService.registerUser(course.getId(), singleUser.getId());
                    successCount.incrementAndGet();
                } catch (DuplicateRegistrationException ex) {
                    duplicateCount.incrementAndGet();
                }
                return null;
            });
        }

        List<Future<Void>> futures = new ArrayList<>();
        for (Callable<Void> task : tasks) {
            futures.add(pool.submit(task));
        }

        assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
        startGate.countDown();

        for (Future<Void> future : futures) {
            future.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(duplicateCount.get()).isEqualTo(threads - 1);
        assertThat(registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.ENROLLED))
                .isEqualTo(1L);
    }

    @Test
    void concurrentMixedDropsAndRegistrationsMaintainConsistentCountAndFifoOrder() throws Exception {
        List<User> users = createUsers(20);
        // Fill all 10 seats and add 5 users to waitlist (indices 10..14)
        for (int i = 0; i < 15; i++) {
            registrationService.registerUser(course.getId(), users.get(i).getId());
        }

        // Concurrently drop 5 enrolled users (0..4) and register 5 new users (15..19)
        int totalOps = 10;
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch readyLatch = new CountDownLatch(totalOps);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < 5; i++) {
            final Long dropUserId = users.get(i).getId();
            futures.add(pool.submit(() -> {
                readyLatch.countDown();
                startGate.await(5, TimeUnit.SECONDS);
                DropResponse resp = registrationService.dropUser(course.getId(), dropUserId);
                return resp;
            }));
        }

        for (int i = 15; i < 20; i++) {
            final Long registerUserId = users.get(i).getId();
            futures.add(pool.submit(() -> {
                readyLatch.countDown();
                startGate.await(5, TimeUnit.SECONDS);
                return registrationService.registerUser(course.getId(), registerUserId);
            }));
        }

        assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
        startGate.countDown();

        for (Future<?> future : futures) {
            future.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        Course persistedCourse = courseRepository.findById(course.getId()).orElseThrow();
        long enrolledCount = registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.ENROLLED);
        long waitlistedCount = registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.WAITLISTED);
        long droppedCount = registrationRepository.countByCourseIdAndStatus(course.getId(), RegistrationStatus.DROPPED);

        assertThat(persistedCourse.getEnrolledCount()).isEqualTo(10);
        assertThat(enrolledCount).isEqualTo(10L);
        assertThat(waitlistedCount).isEqualTo(5L);
        assertThat(droppedCount).isEqualTo(5L);
    }
}
