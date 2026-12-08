package kh.sms.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 동시 비밀번호 해시 제한 (S3-T11).
 * At most N hashes at the same time; a hash that cannot start in time is refused as "busy".
 */
// req: NFR-PERF-02, NFR-SCALE-02, BR-057
class BoundedPasswordEncoderTest {

    /** A slow encoder that records the highest number of hashes running at once. */
    static final class SlowEncoder implements PasswordEncoder {
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger highest = new AtomicInteger();
        final long millis;

        SlowEncoder(long millis) {
            this.millis = millis;
        }

        private void work() {
            highest.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                running.decrementAndGet();
            }
        }

        @Override
        public String encode(CharSequence raw) {
            work();
            return "h:" + raw;
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            work();
            return encoded.equals("h:" + raw);
        }
    }

    @Test
    void neverRunsMoreHashesThanTheLimit() throws Exception {
        SlowEncoder slow = new SlowEncoder(40);
        PasswordEncoder bounded = new BoundedPasswordEncoder(slow, 2, Duration.ofSeconds(10));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> bounded.matches("pw", "h:pw")));
            }
            for (Future<Boolean> r : results) {
                assertThat(r.get(10, TimeUnit.SECONDS)).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(slow.highest.get()).isEqualTo(2);
        assertThat(bounded.encode("x")).isEqualTo("h:x");
    }

    @Test
    void refusesAsBusyWhenNoSlotFreesInTime() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        PasswordEncoder blocking = new PasswordEncoder() {
            @Override
            public String encode(CharSequence raw) {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "h";
            }

            @Override
            public boolean matches(CharSequence raw, String encoded) {
                return true;
            }
        };
        PasswordEncoder bounded = new BoundedPasswordEncoder(blocking, 1, Duration.ofMillis(50));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = pool.submit(() -> bounded.encode("a"));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> bounded.matches("b", "h"))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.code()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("h");
            assertThat(bounded.matches("b", "h")).isTrue();            // the slot is free again
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void releasesTheSlotWhenTheHashFails() {
        PasswordEncoder failing = new PasswordEncoder() {
            @Override
            public String encode(CharSequence raw) {
                throw new IllegalStateException("boom");
            }

            @Override
            public boolean matches(CharSequence raw, String encoded) {
                return false;
            }
        };
        PasswordEncoder bounded = new BoundedPasswordEncoder(failing, 1, Duration.ofMillis(50));
        assertThatThrownBy(() -> bounded.encode("a")).hasMessage("boom");
        assertThat(bounded.matches("a", "b")).isFalse();                 // would be refused if the slot leaked
    }

    @Test
    void defaultLimitIsHalfTheCores() {
        assertThat(BoundedPasswordEncoder.limit(0, 16)).isEqualTo(8);
        assertThat(BoundedPasswordEncoder.limit(0, 1)).isEqualTo(1);
        assertThat(BoundedPasswordEncoder.limit(3, 16)).isEqualTo(3);
        assertThatThrownBy(() -> new BoundedPasswordEncoder(new SlowEncoder(0), 0, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
