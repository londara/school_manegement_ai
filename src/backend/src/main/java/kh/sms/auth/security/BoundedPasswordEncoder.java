package kh.sms.auth.security;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 동시에 실행되는 비밀번호 해시 수를 제한한다 (벌크헤드).
 * Limits how many password hashes run at the same time (bulkhead).
 *
 * <p>Argon2id is slow on purpose: each hash takes a full CPU core and about 19 MB of memory. Without a limit, a
 * burst of logins (every teacher at 7:00, or everyone after a restart) runs up to one hash per web thread, fills
 * the CPU and the heap, and every other request — taking attendance included — slows down until the database
 * pool times out. With the limit, extra logins wait their turn; a login that cannot start within
 * {@code waitTimeout} gets {@code SERVICE_UNAVAILABLE} ("busy, try again") instead of slowing everyone down.
 * Found by the first load test (S3-T11).
 */
// req: NFR-PERF-02, NFR-PERF-03, NFR-SCALE-02, BR-057
public final class BoundedPasswordEncoder implements PasswordEncoder {

    private final PasswordEncoder delegate;
    private final Semaphore permits;
    private final long waitNanos;

    /**
     * 생성자.
     * Creates the encoder.
     *
     * @param delegate      the real (slow) encoder
     * @param maxConcurrent hashes allowed at the same time (at least 1)
     * @param waitTimeout   how long a hash may wait for its turn
     */
    public BoundedPasswordEncoder(PasswordEncoder delegate, int maxConcurrent, Duration waitTimeout) {
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrent must be at least 1");
        }
        this.delegate = delegate;
        this.permits = new Semaphore(maxConcurrent, true);
        this.waitNanos = waitTimeout.toNanos();
    }

    /**
     * 설정값에서 동시 해시 수를 정한다: 0 이하이면 CPU 코어의 절반 (최소 1).
     * Hashes allowed at the same time: the setting, or half the CPU cores (at least 1) when it is 0 or less,
     * so hashing never takes more than half the machine.
     *
     * @param configured setting value
     * @param cores      available processors
     * @return the limit
     */
    public static int limit(int configured, int cores) {
        return configured > 0 ? configured : Math.max(1, cores / 2);
    }

    @Override
    public String encode(CharSequence rawPassword) {
        return bounded(() -> delegate.encode(rawPassword));
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        return bounded(() -> delegate.matches(rawPassword, encodedPassword));
    }

    @Override
    public boolean upgradeEncoding(String encodedPassword) {
        return delegate.upgradeEncoding(encodedPassword);   // no hashing
    }

    private <T> T bounded(Supplier<T> hash) {
        boolean acquired;
        try {
            acquired = permits.tryAcquire(waitNanos, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        if (!acquired) {
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        try {
            return hash.get();
        } finally {
            permits.release();
        }
    }
}
