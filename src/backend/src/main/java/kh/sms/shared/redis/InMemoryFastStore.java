package kh.sms.shared.redis;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 메모리 키-값 저장소 (테스트, Redis 장애 시 대체).
 * In-memory store: used in tests and as the per-process fallback when Redis is unavailable.
 */
// req: NFR-AVAIL-04 (core functions keep working without Redis)
public class InMemoryFastStore implements FastStore {

    private record Entry(String value, long expiresAtNanos) {
        boolean expired(long now) {
            return expiresAtNanos != 0 && now - expiresAtNanos >= 0;
        }
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private static long deadline(Duration ttl) {
        return ttl == null || ttl.isZero() ? 0 : System.nanoTime() + ttl.toNanos();
    }

    private Entry live(String key) {
        Entry e = entries.get(key);
        if (e != null && e.expired(System.nanoTime())) {
            entries.remove(key, e);
            return null;
        }
        return e;
    }

    @Override
    public long increment(String key, Duration ttl) {
        Entry updated = entries.compute(key, (k, e) -> {
            long now = System.nanoTime();
            if (e == null || e.expired(now)) {
                return new Entry("1", deadline(ttl));
            }
            return new Entry(Long.toString(Long.parseLong(e.value()) + 1), e.expiresAtNanos());
        });
        return Long.parseLong(updated.value());
    }

    @Override
    public boolean putIfAbsent(String key, String value, Duration ttl) {
        live(key);
        return entries.putIfAbsent(key, new Entry(value, deadline(ttl))) == null;
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        entries.put(key, new Entry(value, deadline(ttl)));
    }

    @Override
    public Optional<String> get(String key) {
        Entry e = live(key);
        return e == null ? Optional.empty() : Optional.of(e.value());
    }

    @Override
    public void delete(String key) {
        entries.remove(key);
    }

    @Override
    public Duration timeToLive(String key) {
        Entry e = live(key);
        if (e == null || e.expiresAtNanos() == 0) {
            return Duration.ZERO;
        }
        return Duration.ofNanos(Math.max(0, e.expiresAtNanos() - System.nanoTime()));
    }

    @Override
    public boolean deleteIfEquals(String key, String expected) {
        Entry e = live(key);
        return e != null && e.value().equals(expected) && entries.remove(key, e);
    }

    @Override
    public boolean expireIfEquals(String key, String expected, Duration ttl) {
        boolean[] done = {false};
        entries.computeIfPresent(key, (k, e) -> {
            if (e.expired(System.nanoTime())) {
                return null;
            }
            if (!e.value().equals(expected)) {
                return e;
            }
            done[0] = true;
            return new Entry(e.value(), deadline(ttl));
        });
        return done[0];
    }

    /** 테스트용 초기화. Clears everything (tests). */
    public void clear() {
        entries.clear();
    }
}
