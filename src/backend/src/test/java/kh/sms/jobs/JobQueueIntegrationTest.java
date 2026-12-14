package kh.sms.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUserAuthentication;
import kh.sms.shared.security.RoleGrant;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * PostgreSQL 작업 큐 통합 테스트 (H2).
 * Job queue: run, progress, retries with back-off, business failures, stuck jobs, no double claims,
 * owner-only status (API-JOB-01).
 */
// req: S2-T02, FR-OPS-002, ADR-007 (amended), API-JOB-01
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JobQueueIntegrationTest {

    /** A clock the test can move forward. */
    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2030-01-01T00:00:00Z"));

        void advance(Duration d) {
            now.updateAndGet(i -> i.plus(d));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    static final AtomicInteger FLAKY_CALLS = new AtomicInteger();
    static final AtomicInteger BUSY_CALLS = new AtomicInteger();

    @TestConfiguration
    static class Handlers {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }

        @Bean
        JobHandler okHandler() {
            return handler("TEST_OK", ctx -> {
                ctx.progress(50, "half");
                @SuppressWarnings("unchecked")
                Map<String, Object> input = ctx.payload(Map.class);
                return JobResult.of(Map.of("rows", input.get("rows")));
            });
        }

        @Bean
        JobHandler flakyHandler() {
            return handler("TEST_FLAKY", ctx -> {
                if (FLAKY_CALLS.incrementAndGet() == 1) {
                    throw new IllegalStateException("temporary problem");
                }
                return JobResult.of(Map.of("attempt", ctx.attempt()));
            });
        }

        @Bean
        JobHandler busyHandler() {
            return handler("TEST_BUSY", ctx -> {
                if (BUSY_CALLS.incrementAndGet() == 1) {
                    throw new kh.sms.shared.error.ApiException(ErrorCode.SERVICE_UNAVAILABLE);
                }
                return JobResult.of(Map.of("attempt", ctx.attempt()));
            });
        }

        @Bean
        JobHandler rowsHandler() {
            return handler("TEST_ROWS", ctx -> {
                throw new JobFailure(ErrorCode.IMPORT_ROW_ERRORS, Map.of("count", 3), Map.of("errors", 3), null);
            });
        }

        @Bean
        JobHandler boomHandler() {
            return handler("TEST_BOOM", ctx -> {
                throw new java.io.IOException("always broken");
            });
        }

        interface Body {
            JobResult run(JobContext ctx) throws Exception;
        }

        static JobHandler handler(String type, Body body) {
            return new JobHandler() {
                @Override
                public String type() {
                    return type;
                }

                @Override
                public JobResult run(JobContext context) throws Exception {
                    return body.run(context);
                }
            };
        }
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private JobQueue queue;
    @Autowired
    private JobWorker worker;
    @Autowired
    private JobRepository repository;
    @Autowired
    private MutableClock clock;
    @Autowired
    private io.micrometer.core.instrument.MeterRegistry meters;

    private long ownerId;
    private Cookie owner;
    private Cookie other;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        jdbc.sql("delete from jobs").update();
        FLAKY_CALLS.set(0);
        BUSY_CALLS.set(0);
        TestAccounts data = new TestAccounts(jdbc, passwords);
        long school = data.school(data.district());
        String a = TestAccounts.unique("jobowner");
        String b = TestAccounts.unique("jobother");
        ownerId = data.user(a, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        data.user(b, false, "SCHOOL_DIRECTOR", "SCHOOL", school);
        owner = TestAccounts.cookies(mvc, a)[0];
        other = TestAccounts.cookies(mvc, b)[0];
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private long enqueueAsOwner(String type, Object payload) {
        CurrentUser user = new CurrentUser(ownerId, "owner", List.of(new RoleGrant("SCHOOL_DIRECTOR", "SCHOOL", 1L)),
                Set.of("STUDENT_EDIT"), false, null);
        SecurityContextHolder.getContext().setAuthentication(new CurrentUserAuthentication(user));
        try {
            return queue.enqueue(type, null, payload);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String statusOf(long id) {
        return jdbc.sql("select status from jobs where id = ?").param(id).query(String.class).single();
    }

    @Test
    void jobRunsWithProgressAndOnlyTheOwnerSeesIt() throws Exception {
        long id = enqueueAsOwner("TEST_OK", Map.of("rows", 3));
        mvc.perform(get("/api/v1/jobs/" + id).cookie(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("QUEUED"));

        assertThat(worker.runPending()).isEqualTo(1);

        mvc.perform(get("/api/v1/jobs/" + id).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.progress").value(100))
                .andExpect(jsonPath("$.result.rows").value(3))
                .andExpect(jsonPath("$.error").doesNotExist());
        // someone else's job: 404, no hint that it exists
        mvc.perform(get("/api/v1/jobs/" + id).cookie(other))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // req: NFR-OPS-MON (alert when a nightly job did not succeed)
    @Test
    void finishedAttemptsAreCountedPerTypeAndOutcome() {
        // every handler's series exists from the start, so increase() in an alert also sees the first run
        assertThat(meters.find(JobWorker.FINISHED).tags("type", "RETENTION", "outcome", "succeeded").counter())
                .isNotNull();
        double before = meters.counter(JobWorker.FINISHED, "type", "TEST_OK", "outcome", "succeeded").count();
        enqueueAsOwner("TEST_OK", Map.of("rows", 1));
        assertThat(worker.runPending()).isEqualTo(1);
        assertThat(meters.counter(JobWorker.FINISHED, "type", "TEST_OK", "outcome", "succeeded").count())
                .isEqualTo(before + 1);
    }

    @Test
    void aJobIsDueTheMomentAfterItWasQueuedEvenWithinOneMicrosecond() {
        // the clock reads 500 ns into a microsecond; the database would round the stored time up (S4-T11)
        clock.advance(Duration.ofNanos(1_000 - clock.instant().getNano() % 1_000 + 500));
        long id = enqueueAsOwner("TEST_OK", Map.of("rows", 1));
        clock.advance(Duration.ofNanos(200));
        assertThat(worker.runPending()).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");
    }

    @Test
    void temporaryFailureIsRetriedAfterTheBackOff() {
        long id = enqueueAsOwner("TEST_FLAKY", Map.of());
        worker.runPending();
        assertThat(statusOf(id)).isEqualTo("QUEUED");
        // not due yet: the first retry waits 30 s
        assertThat(worker.runPending()).isZero();
        clock.advance(Duration.ofSeconds(31));
        assertThat(worker.runPending()).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.sql("select attempts from jobs where id = ?").param(id).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void busyIsRetriedLaterNotFailed() {
        long id = enqueueAsOwner("TEST_BUSY", Map.of());
        worker.runPending();
        assertThat(statusOf(id)).isNotEqualTo("FAILED");
        clock.advance(Duration.ofHours(1));
        worker.runPending();
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");
    }

    @Test
    void businessFailureEndsAtOnceWithALocalizedMessage() throws Exception {
        long id = enqueueAsOwner("TEST_ROWS", Map.of());
        worker.runPending();
        assertThat(statusOf(id)).isEqualTo("FAILED");
        mvc.perform(get("/api/v1/jobs/" + id).cookie(owner).header("Accept-Language", "km"))
                .andExpect(jsonPath("$.error.code").value("IMPORT_ROW_ERRORS"))
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("៣")))
                .andExpect(jsonPath("$.result.errors").value(3));
        mvc.perform(get("/api/v1/jobs/" + id).cookie(owner).header("Accept-Language", "en"))
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.startsWith("3 rows have errors")));
    }

    @Test
    void givesUpAfterTheLastAttempt() throws Exception {
        long id = enqueueAsOwner("TEST_BOOM", Map.of());
        for (int i = 0; i < 3; i++) {
            worker.runPending();
            clock.advance(Duration.ofHours(1));
        }
        assertThat(statusOf(id)).isEqualTo("FAILED");
        mvc.perform(get("/api/v1/jobs/" + id).cookie(owner).header("Accept-Language", "en"))
                .andExpect(jsonPath("$.error.code").value("JOB_FAILED"))
                .andExpect(jsonPath("$.error.message").value("The task could not be finished. Please try again."));
    }

    @Test
    void unknownJobTypeFails() {
        long id = enqueueAsOwner("NO_SUCH_TYPE", Map.of());
        worker.runPending();
        assertThat(statusOf(id)).isEqualTo("FAILED");
    }

    @Test
    void jobOfADeadWorkerIsPickedUpAgain() {
        long id = enqueueAsOwner("TEST_OK", Map.of("rows", 1));
        assertThat(repository.claim("dead-worker", 5)).hasSize(1);   // claimed, then the worker "dies"
        assertThat(statusOf(id)).isEqualTo("RUNNING");
        assertThat(worker.recoverStuck()).isZero();                     // heartbeat still fresh
        clock.advance(Duration.ofMinutes(6));
        assertThat(worker.recoverStuck()).isEqualTo(1);
        assertThat(worker.runPending()).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");
    }

    // req: release review CX-3-01 — a stuck attempt claimed again by the same process cannot record its outcome
    @Test
    void anOldAttemptCannotFinishTheJobOfTheNewOne() {
        long id = enqueueAsOwner("TEST_OK", Map.of("rows", 1));
        JobRepository.ClaimedJob first = repository.claim("same-worker", 5).getFirst();
        clock.advance(Duration.ofMinutes(6));
        assertThat(worker.recoverStuck()).isEqualTo(1);                 // the first attempt looks dead
        JobRepository.ClaimedJob second = repository.claim("same-worker", 5).getFirst();
        assertThat(second.attempts()).isEqualTo(first.attempts() + 1);
        // N-08: one token, made once, is what the row holds
        assertThat(second.lock()).isEqualTo(JobRepository.lockToken("same-worker", second.attempts()));
        assertThat(jdbc.sql("select locked_by from jobs where id = ?").param(id).query(String.class).single())
                .isEqualTo(second.lock());
        // N-08: the old attempt's heartbeat neither keeps the job alive nor overwrites the new attempt's progress
        assertThat(repository.progress(id, first.lock(), 10, "old attempt")).isFalse();
        assertThat(repository.progress(id, second.lock(), 20, "new attempt")).isTrue();
        assertThat(jdbc.sql("select progress_message from jobs where id = ?").param(id).query(String.class).single())
                .isEqualTo("new attempt");

        // the first attempt wakes up and fails: it must not touch the job the second attempt is running
        repository.fail(JobRepository.lockToken("same-worker", first.attempts()), id, "JOB_FAILED", null, null, null);
        assertThat(statusOf(id)).isEqualTo("RUNNING");
        repository.succeed(JobRepository.lockToken("same-worker", second.attempts()), id, null, null);
        assertThat(statusOf(id)).isEqualTo("SUCCEEDED");
    }

    @Test
    void parallelWorkersNeverTakeTheSameJob() throws Exception {
        for (int i = 0; i < 40; i++) {
            enqueueAsOwner("TEST_OK", Map.of("rows", i));
        }
        List<Long> taken = Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                String name = "worker-" + w;
                futures.add(pool.submit(() -> {
                    List<JobRepository.ClaimedJob> got;
                    while (!(got = repository.claim(name, 3)).isEmpty()) {
                        got.forEach(j -> taken.add(j.id()));
                    }
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        }
        assertThat(taken).hasSize(40).doesNotHaveDuplicates();
    }

    @Test
    void retryDelayDoublesUpToTheLimit() {
        JobProperties p = new JobProperties(null, Duration.ofSeconds(1), 8, Duration.ofMinutes(5),
                Duration.ofSeconds(30), Duration.ofMinutes(30), 3);
        assertThat(p.retryDelay(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(p.retryDelay(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(p.retryDelay(10)).isEqualTo(Duration.ofMinutes(30));
    }
}
