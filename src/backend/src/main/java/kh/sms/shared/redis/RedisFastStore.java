package kh.sms.shared.redis;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Redis 키-값 저장소. Redis 오류 시 메모리 저장소로 대체한다.
 * Redis-backed store; on any Redis error it falls back to the in-memory store (NFR-AVAIL-04).
 *
 * <p>Commands used: INCR, PEXPIRE, SET NX PX, GET, DEL, PTTL and EVAL — all available since Redis 2.6,
 * so it works with the local Windows Redis 3.0.504 and the server Redis 8 (RISK-021).
 */
// req: ADR-003 #7, NFR-AVAIL-04, RISK-021
public class RedisFastStore implements FastStore {

    private static final Logger LOG = LoggerFactory.getLogger(RedisFastStore.class);
    private static final long WARN_EVERY_NANOS = Duration.ofMinutes(1).toNanos();

    /** INCR and set the expiry only for a new key, atomically. */
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local v = redis.call('INCR', KEYS[1])
            if v == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return v""", Long.class);

    /** Compare-and-delete (N-07). EVAL exists since Redis 2.6, so the local Redis 3.0 has it (RISK-021). */
    private static final DefaultRedisScript<Long> DELETE_IF_EQUALS = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0""", Long.class);

    /** Compare-and-expire (N-07). */
    private static final DefaultRedisScript<Long> EXPIRE_IF_EQUALS = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('PEXPIRE', KEYS[1], ARGV[2]) end
            return 0""", Long.class);

    private final StringRedisTemplate redis;
    private final InMemoryFastStore fallback;
    private final AtomicLong lastWarn = new AtomicLong();

    /**
     * 생성자.
     * Creates the store.
     *
     * @param redis    Redis template
     * @param fallback in-memory store used when Redis fails
     */
    public RedisFastStore(StringRedisTemplate redis, InMemoryFastStore fallback) {
        this.redis = redis;
        this.fallback = fallback;
    }

    private void warn(RuntimeException e) {
        long now = System.nanoTime();
        long last = lastWarn.get();
        if (now - last > WARN_EVERY_NANOS && lastWarn.compareAndSet(last, now)) {
            LOG.warn("Redis unavailable, using in-memory fallback: {}", e.getClass().getSimpleName());
        }
    }

    @Override
    public long increment(String key, Duration ttl) {
        try {
            Long v = redis.execute(INCREMENT, List.of(key), Long.toString(ttl.toMillis()));
            return v == null ? fallback.increment(key, ttl) : v;
        } catch (RuntimeException e) {
            warn(e);
            return fallback.increment(key, ttl);
        }
    }

    @Override
    public boolean putIfAbsent(String key, String value, Duration ttl) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, value, ttl));
        } catch (RuntimeException e) {
            warn(e);
            return fallback.putIfAbsent(key, value, ttl);
        }
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (RuntimeException e) {
            warn(e);
            fallback.put(key, value, ttl);
        }
    }

    @Override
    public Optional<String> get(String key) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(key));
        } catch (RuntimeException e) {
            warn(e);
            return fallback.get(key);
        }
    }

    @Override
    public void delete(String key) {
        try {
            redis.delete(key);
        } catch (RuntimeException e) {
            warn(e);
        }
        fallback.delete(key);
    }

    @Override
    public Duration timeToLive(String key) {
        try {
            Long ms = redis.getExpire(key, TimeUnit.MILLISECONDS);
            return ms == null || ms < 0 ? Duration.ZERO : Duration.ofMillis(ms);
        } catch (RuntimeException e) {
            warn(e);
            return fallback.timeToLive(key);
        }
    }

    @Override
    public boolean deleteIfEquals(String key, String expected) {
        boolean deleted;
        try {
            Long n = redis.execute(DELETE_IF_EQUALS, List.of(key), expected);
            deleted = n != null && n > 0;
        } catch (RuntimeException e) {
            warn(e);
            deleted = false;
        }
        // the key may have been written to memory while Redis was down
        return fallback.deleteIfEquals(key, expected) || deleted;
    }

    @Override
    public boolean expireIfEquals(String key, String expected, Duration ttl) {
        try {
            Long n = redis.execute(EXPIRE_IF_EQUALS, List.of(key), expected, Long.toString(ttl.toMillis()));
            return n != null && n > 0;
        } catch (RuntimeException e) {
            warn(e);
            return fallback.expireIfEquals(key, expected, ttl);
        }
    }
}
