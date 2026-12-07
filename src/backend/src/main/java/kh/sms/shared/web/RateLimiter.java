package kh.sms.shared.web;

import java.time.Duration;
import java.util.OptionalLong;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.redis.FastStore;
import org.springframework.stereotype.Component;

/**
 * 고정 창 요청 제한 (Redis 카운터).
 * Fixed-window rate limiter on Redis counters (API §6.5).
 *
 * <p>Uses INCR + PEXPIRE only (works on Redis 3.0 and 8). If Redis is down the per-process fallback
 * still limits each instance (NFR-AVAIL-04).
 */
// req: NFR-SEC-RATE, API §6.5, ADR-006 #11
@Component
public class RateLimiter {

    private final FastStore store;

    /**
     * 생성자.
     * Creates the limiter.
     *
     * @param store key-value store
     */
    public RateLimiter(FastStore store) {
        this.store = store;
    }

    /**
     * 요청을 세고, 한도를 넘으면 기다릴 초를 돌려준다.
     * Counts a request; returns the seconds to wait when the limit is exceeded.
     *
     * @param key    limit key, e.g. {@code login:ip:10.0.0.1}
     * @param limit  allowed requests per window
     * @param window window length
     * @return empty when allowed, otherwise seconds until the window resets
     */
    // req: API §6.5
    public OptionalLong check(String key, int limit, Duration window) {
        String k = "rl:" + key;
        long count = store.increment(k, window);
        if (count <= limit) {
            return OptionalLong.empty();
        }
        long seconds = Math.max(1, (store.timeToLive(k).toMillis() + 999) / 1000);
        return OptionalLong.of(seconds);
    }

    /**
     * 한도를 넘으면 RATE_LIMITED 예외.
     * Throws {@code RATE_LIMITED} (with {@code Retry-After}) when the limit is exceeded.
     *
     * @param key    limit key
     * @param limit  allowed requests per window
     * @param window window length
     */
    // req: API §6.5, A.2 RATE_LIMITED
    public void enforce(String key, int limit, Duration window) {
        OptionalLong wait = check(key, limit, window);
        if (wait.isPresent()) {
            throw ApiException.rateLimited(wait.getAsLong());
        }
    }
}
