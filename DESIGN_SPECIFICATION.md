# Course Registration Service — Design Specification

## 1. Overview

This document specifies the architecture, PostgreSQL data model, REST API contract, concurrency control & locking strategy, key operational proportions/invariants, and architectural tradeoffs for the **Course Registration Service**.

The service provides:
- **Course Enrollment** with a default **10-seat capacity** per course.
- **Duplicate Prevention** prohibiting a user from holding multiple active entries (`ENROLLED` or `WAITLISTED`) for the same course.
- **FIFO Waitlist & Automatic Promotion** when enrollment exceeds capacity and a seat subsequently opens due to a drop.
- **Prerequisite Enforcement** verifying user attributes stored in PostgreSQL (`age > 19`, `degree` in `{BACHELOR, MASTER}`, `specialization = "Computer Science"`).
- **Multi-System Concurrency Safety** preventing lost updates, over-enrollment, waitlist inversions, or corrupted state when requests arrive concurrently from multiple application instances.

---

## 2. Architecture & Data Model

### 2.1 Logical Components

```
HTTP Clients (Multiple Instances / Systems)
       │
       ▼
CourseRegistrationController   (POST register, DELETE drop)
       │
       ▼
CourseRegistrationService      (@Transactional READ_COMMITTED + Course PESSIMISTIC_WRITE lock)
  ├── PrerequisiteValidator    (Age > 19, Degree BACHELOR|MASTER, Specialization CS)
  ├── CourseRepository         (SELECT ... FOR UPDATE on courses)
  ├── UserRepository           (User profiles in PostgreSQL)
  └── RegistrationRepository   (Active uniqueness + FIFO waitlist index queries)
       │
       ▼
PostgreSQL Database            (Single source of truth across all nodes)
```

### 2.2 PostgreSQL Schema

1. **`app_users`**
   - `id` (`BIGINT` PK, identity)
   - `full_name` (`VARCHAR(120)`, not null)
   - `email` (`VARCHAR(180)`, unique, not null)
   - `age` (`INTEGER`, not null)
   - `degree` (`VARCHAR(30)`, not null — `HIGH_SCHOOL`, `ASSOCIATE`, `BACHELOR`, `MASTER`, `PHD`)
   - `specialization` (`VARCHAR(100)`, not null)
   - `created_at` (`TIMESTAMPTZ`, not null)

2. **`courses`**
   - `id` (`BIGINT` PK, identity)
   - `code` (`VARCHAR(40)`, unique, not null)
   - `title` (`VARCHAR(200)`, not null)
   - `seat_capacity` (`INTEGER`, not null, default `10`)
   - `enrolled_count` (`INTEGER`, not null, default `0`)
   - `next_waitlist_seq` (`BIGINT`, not null, default `0`)
   - `prereq_min_age_exclusive` (`INTEGER`, not null, default `19`)
   - `prereq_allowed_degrees` (`VARCHAR(100)`, not null, default `'BACHELOR,MASTER'`)
   - `prereq_specialization` (`VARCHAR(100)`, not null, default `'Computer Science'`)
   - `version` (`BIGINT`, not null — JPA `@Version` defense-in-depth)

3. **`registrations`**
   - `id` (`BIGINT` PK, identity)
   - `course_id` (`BIGINT` FK -> `courses.id`, not null)
   - `user_id` (`BIGINT` FK -> `app_users.id`, not null)
   - `status` (`VARCHAR(20)`, not null — `ENROLLED`, `WAITLISTED`, `DROPPED`)
   - `waitlist_seq` (`BIGINT`, nullable — strictly increasing per-course FIFO ticket while `WAITLISTED`, `NULL` otherwise)
   - `active_marker` (`BOOLEAN`, nullable — `TRUE` while `ENROLLED` or `WAITLISTED`, `NULL` when `DROPPED`)
   - `registered_at`, `waitlisted_at`, `promoted_at`, `dropped_at` (`TIMESTAMPTZ`)

**Key Constraints & Indexes:**
- `uq_registration_active_user_course`: `UNIQUE (course_id, user_id, active_marker)`
  Because SQL treats `NULL` values as distinct in unique indexes, `(course_id, user_id, TRUE)` can appear at most once—enforcing strict duplicate prevention at the storage layer while preserving historical `DROPPED` rows (`active_marker = NULL`).
- `idx_registration_waitlist_fifo`: `INDEX (course_id, status, waitlist_seq)`
  Supports $O(\log N)$ lookup of the next FIFO promotion candidate (`ORDER BY waitlist_seq ASC LIMIT 1`).
- `idx_registration_course_user`: `INDEX (course_id, user_id)`
  Speeds up active registration and repeated-drop checks.

### 2.3 Database Initialization

- Run `db/init-postgres.sql` (`CREATE DATABASE course_registration;`) against local PostgreSQL.
- `DatabaseSeeder` (`ApplicationRunner`) idempotently seeds course `CS-501` (capacity `10`, default CS prerequisite) and 15 sample user profiles (12 eligible + 3 prerequisite-failure cases) on first startup.

---

## 3. API Design

### 3.1 Register User for a Course

- **Endpoint:** `POST /api/courses/{courseId}/registrations`
- **Request Body:**
  ```json
  {
    "userId": 1
  }
  ```
- **Success Response (`201 Created`):**
  - When seat is available (`enrolledCount < 10`):
    ```json
    {
      "registrationId": 101,
      "courseId": 1,
      "courseCode": "CS-501",
      "userId": 1,
      "userEmail": "student1@university.edu",
      "status": "ENROLLED",
      "seatCapacity": 10,
      "enrolledCount": 1,
      "waitlistPosition": null,
      "message": "User enrolled successfully",
      "timestamp": "2026-11-30T12:55:00Z"
    }
    ```
  - When course is full (`enrolledCount == 10`): `status` is `"WAITLISTED"` and `waitlistPosition` is the 1-based FIFO position (`1`, `2`, ...).
- **Error Responses:**
  - `400 Bad Request` (`VALIDATION_ERROR`): missing or non-positive `userId`.
  - `404 Not Found` (`RESOURCE_NOT_FOUND`): unknown `courseId` or `userId`.
  - `409 Conflict` (`DUPLICATE_REGISTRATION`): user already `ENROLLED` or `WAITLISTED` in this course.
  - `422 Unprocessable Entity` (`PREREQUISITE_NOT_MET`): user fails age (`> 19`), degree (`BACHELOR` or `MASTER`), or specialization (`Computer Science`), with per-rule violation `details`.
  - `503 Service Unavailable` (`LOCK_CONTENTION`): pessimistic lock timeout under extreme contention.

### 3.2 Drop User from a Course

- **Endpoint:** `DELETE /api/courses/{courseId}/registrations/{userId}`
- **Success Response (`200 OK`):**
  ```json
  {
    "registrationId": 101,
    "courseId": 1,
    "courseCode": "CS-501",
    "droppedUserId": 1,
    "status": "DROPPED",
    "seatCapacity": 10,
    "enrolledCount": 10,
    "promotedUserId": 11,
    "promotedUserEmail": "student11@university.edu",
    "message": "User dropped from course and waitlisted user 11 was promoted via FIFO",
    "timestamp": "2026-11-30T12:56:00Z"
  }
  ```
  If no user is waitlisted, `enrolledCount` decrements (`10 -> 9`) and `promotedUserId` / `promotedUserEmail` are `null`. If a `WAITLISTED` user drops, they are removed from the queue and `enrolledCount` remains unchanged.
- **Error Responses:**
  - `404 Not Found` (`RESOURCE_NOT_FOUND`): course/user missing, or user has never registered for the course.
  - `409 Conflict` (`INVALID_DROP`): repeated drop when user's registration is already `DROPPED`.

---

## 4. Concurrency Control & Locking Pattern

### 4.1 Why Database-Backed Serialization?
Requests can arrive simultaneously from **different systems / application instances**. In-memory Java primitives (`synchronized`, `ReentrantLock`, `ConcurrentHashMap`, `BlockingQueue`) only coordinate threads inside a single JVM and fail across multiple nodes. Therefore, **PostgreSQL is the single coordination and state boundary**.

### 4.2 Pessimistic Row-Level Lock on `Course`
Every `registerUser` and `dropUser` call runs inside `@Transactional(isolation = Isolation.READ_COMMITTED)` and immediately acquires an exclusive row lock on the target `Course` row:

```sql
SELECT * FROM courses WHERE id = :courseId FOR UPDATE
```

Implemented via `@Lock(LockModeType.PESSIMISTIC_WRITE)` with `jakarta.persistence.lock.timeout = 5000`.

**Why this guarantees correctness:**
1. **Per-Course Serialization, Cross-Course Parallelism:** Concurrent operations on the *same* course serialize cleanly on that course's row lock, while operations on *different* courses proceed in full parallel.
2. **Deadlock Freedom (Consistent Lock Ordering):** Every mutating transaction locks `Course` first, never locks multiple courses, and never locks `Registration` before `Course`. A single-root lock hierarchy makes lock-cycle deadlocks impossible.
3. **Commit-Ordered FIFO Waitlist:** `courses.next_waitlist_seq` is incremented inside the locked transaction rather than using wall-clock timestamps (which can tie or skew across systems) or an unlocked global `SEQUENCE` (where transaction A can acquire `seq=1` and commit *after* transaction B with `seq=2`). Under the `Course` row lock, `waitlist_seq` order equals commit order.
4. **Atomic Drop + Promotion:** Decrementing `enrolled_count`, marking the dropper `DROPPED` (`active_marker = NULL`), selecting the lowest `waitlist_seq`, promoting that user to `ENROLLED`, and incrementing `enrolled_count` all happen atomically before the `Course` lock is released.

---

## 5. Key Proportions & Invariants

### 5.1 System Invariants
- **Capacity Bound:** $0 \le \text{enrolled\_count} \le \text{seat\_capacity}$ (default `10`).
- **Count Consistency:** `courses.enrolled_count == COUNT(registrations WHERE course_id = c.id AND status = 'ENROLLED')`.
- **Single Active Entry:** At most one row per `(course_id, user_id)` has `active_marker = TRUE`.
- **FIFO Order:** Waitlist promotion always selects $\min(\text{waitlist\_seq})$ among `status = 'WAITLISTED'` rows for the course.

### 5.2 Sizing & Performance Proportions
- **Course Capacity vs. Contention Domain:** A 10-seat course has small per-transaction data footprint (1 course lock + 1–2 registration writes). Typical transaction duration on local/LAN Postgres is ~2–5 ms, sustaining ~200–500 serialized mutations/sec per course without starvation.
- **HikariCP Pool (`maximum-pool-size = 20`, `minimum-idle = 5`) vs. Lock Timeout (`5000 ms`):**
  - Keeping `connection-timeout = 5000 ms` and `jakarta.persistence.lock.timeout = 5000 ms` bounds tail latency and prevents request threads from piling up indefinitely on a hot course.
  - Pool size `20` accommodates multiple concurrent requests across courses while preventing connection exhaustion on PostgreSQL's default `max_connections = 100` when scaled across 3–4 app instances ($4 \times 20 = 80 < 100$).
- **Algorithmic Complexity:**
  - Course lock acquisition: $O(1)$ PK index lookup.
  - Duplicate active registration check: $O(\log N)$ via `uq_registration_active_user_course`.
  - Next FIFO candidate lookup: $O(\log W)$ via `idx_registration_waitlist_fifo` where $W$ is waitlist length.

---

## 6. Architectural Tradeoffs

| Decision | Chosen Approach | Alternative Considered | Tradeoff Analysis |
|---|---|---|---|
| **Concurrency Control** | Pessimistic row lock (`SELECT ... FOR UPDATE`) on `Course` | Optimistic locking (`@Version` + retry) | Under high contention for 10 seats, optimistic locking causes frequent `OptimisticLockException` aborts and wasted retries; pessimistic locking serializes cleanly at the DB row level at the cost of holding the DB connection briefly while waiting. |
| **Multi-Node Coordination** | PostgreSQL ACID row locks | Distributed lock (Redis / Redlock) | Redis locks add external infrastructure and split-brain/TTL-expiry edge cases if a JVM pauses (GC) after acquiring the lock; Postgres `FOR UPDATE` ties lock lifetime directly to the ACID transaction commit/rollback. |
| **Waitlist Ordering** | Monotonic `next_waitlist_seq` on locked `Course` row | `created_at` timestamp or unlocked DB `SEQUENCE` | Timestamps suffer clock skew across nodes and millisecond ties; unlocked DB `SEQUENCE` values can commit out of order. Locking `Course` makes sequence allocation deterministic and gap-free. |
| **Seat Tracking** | Materialized `enrolled_count` column on `courses` | Dynamic `SELECT COUNT(*)` on `registrations` | Avoids scanning active registration rows on every request and gives a single row to lock; requires discipline to mutate `enrolled_count` only inside the `Course` lock (enforced via domain methods). |
| **Drop History & Uniqueness** | `active_marker` (`TRUE`/`NULL`) unique constraint | Deleting dropped rows from `registrations` | Keeping `DROPPED` rows preserves audit history and distinguishes repeated drops (`409 Conflict`) from never-registered drops (`404 Not Found`), while `NULL` still permits future re-enrollment. |
| **Test Database** | H2 (`MODE=PostgreSQL`) for unit/concurrency suite + PostgreSQL in runtime | Requiring live Postgres credentials for `mvn test` | H2 in PostgreSQL mode makes `mvn test` hermetic and fast without hardcoding user DB passwords, though subtle lock/isolation differences should still be validated against PostgreSQL in staging/CI (e.g., via Testcontainers). |

--------------------------------------------------
Prompt Information & Respective Screenshots
--------------------------------------------------

Create a spring service with enrollment, dropping & First in First out waitlist promotion.
One controller endpoint to register user with a course.
The course has a capacity of 10 seats.
User is not allowed to create multiple entries for course registration.
If user registration count is greater than 10. user is pushed to First in First out waitlist promotion queue.
One controller endpoint to drop a user from a course.
If user is dropped from the course, course register user count should be reduced.
If course register user count is less than seat capacity, user from top of promotional queue(using FIFO policy) is added to course register user.
Create a prerequisite with attributes like age (>19), degree (bachelor or master) and specialization(computer science). if user meets these prerequisite then user allowed to register the course.
add unit test cases to verify seat capacity(available capacity, full capacity). 
add unit test cases to cover duplicate requests, FIFO promotion, prerequisite failure, invalid drops or repeated drops.
I have postgres db in local workspace add user data information in db.
Additionally focus on considering data structure for concurrency related issues. because if multiple user tries to register from different system the details should not mix up in the database. Add locking pattern and focused concurrency test where possible. 
Add design specification document describing document, api design, key proportions & tradeoffs.Create a spring service with enrollment, dropping & First in First out waitlist promotion.
One controller endpoint to register user with a course.
The course has a capacity of 10 seats.
User is not allowed to create multiple entries for course registration.
If user registration count is greater than 10. user is pushed to First in First out waitlist promotion queue.
One controller endpoint to drop a user from a course.
If user is dropped from the course, course register user count should be reduced.
If course register user count is less than seat capacity, user from top of promotional queue(using FIFO policy) is added to course register user.
Create a prerequisite with attributes like age (>19), degree (bachelor or master) and specialization(computer science). if user meets these prerequisite then user allowed to register the course.
add unit test cases to verify seat capacity(available capacity, full capacity). 
add unit test cases to cover duplicate requests, FIFO promotion, prerequisite failure, invalid drops or repeated drops.
I have postgres db in local workspace add user data information in db.
Additionally focus on considering data structure for concurrency related issues. because if multiple user tries to register from different system the details should not mix up in the database. Add locking pattern and focused concurrency test where possible. 
Add design specification document describing document, api design, key proportions & tradeoffs.

![alt text](<Db Connection.png>) 

![alt text](<file creation.png>) 

![alt text](Setup.png)