package kh.sms.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * 동시에 들어온 비밀번호 오류도 모두 센다 (BR-055).
 * Wrong passwords sent at the same moment are all counted, so the lock cannot be outrun; a right password does not
 * clear a lock it did not see (independent review of S3-T11).
 */
// req: FR-AUTH-002, BR-055, TC-001-03
@SpringBootTest
@ActiveProfiles("test")
class LockoutCountingIntegrationTest {

    @Autowired
    private AccountRepository accounts;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;

    private long newTeacher() {
        TestAccounts data = new TestAccounts(jdbc, passwords);
        return data.user(TestAccounts.unique("lockrace"), false, "TEACHER", "SCHOOL", data.school(data.district()));
    }

    private boolean locked(long id) {
        return jdbc.sql("select locked_until is not null from users where id = ?").param(id)
                .query(Boolean.class).single();
    }

    @Test
    void parallelWrongPasswordsLockTheAccount() throws Exception {
        long id = newTeacher();
        Instant until = Instant.now().plus(Duration.ofMinutes(15));
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                done.add(pool.submit(() -> {
                    go.await();
                    accounts.recordFailure(id, 5, until);
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> f : done) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(locked(id)).isTrue();
        assertThat(accounts.findLogin(jdbc.sql("select username from users where id = ?").param(id)
                .query(String.class).single()).orElseThrow().failedLogins()).isZero();
    }

    @Test
    void fourFailuresCountWithoutLocking() {
        long id = newTeacher();
        for (int i = 0; i < 4; i++) {
            accounts.recordFailure(id, 5, Instant.now().plus(Duration.ofMinutes(15)));
        }
        assertThat(locked(id)).isFalse();
        assertThat(jdbc.sql("select failed_login_count from users where id = ?").param(id).query(Integer.class).single())
                .isEqualTo(4);
    }

    @Test
    void rightPasswordDoesNotClearALockItDidNotSee() {
        long id = newTeacher();
        Instant now = Instant.now();
        for (int i = 0; i < 5; i++) {
            accounts.recordFailure(id, 5, now.plus(Duration.ofMinutes(15)));
        }
        assertThat(accounts.recordSuccess(id, now)).isFalse();
        assertThat(locked(id)).isTrue();

        assertThat(accounts.recordSuccess(id, now.plus(Duration.ofMinutes(16)))).isTrue();   // after the lock
        assertThat(locked(id)).isFalse();
    }
}
