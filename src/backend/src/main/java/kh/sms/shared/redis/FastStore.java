package kh.sms.shared.redis;

import java.time.Duration;
import java.util.Optional;

/**
 * 짧게 사는 키-값 저장소 (Redis, 장애 시 메모리 대체).
 * Short-lived key-value store: Redis in normal operation, in-memory fallback when Redis is down.
 *
 * <p>Used for rate limits, idempotency keys, login counters and small caches. Uses only commands that
 * exist in Redis 3.0 (the local Windows Redis) as well as Redis 8 (servers): RISK-021.
 * Never the source of truth (ADR-003): losing it must only weaken protection, never lose data (NFR-AVAIL-04).
 */
// req: ADR-003, ADR-006 #6/#11, ADR-007 #5, NFR-AVAIL-04, RISK-021
public interface FastStore {

    /**
     * 값을 1 올린다. 새 키면 만료 시간을 건다.
     * Increments a counter; sets the expiry when the key is new.
     *
     * @param key key
     * @param ttl expiry for a new key
     * @return the value after incrementing
     */
    long increment(String key, Duration ttl);

    /**
     * 키가 없을 때만 저장한다 ({@code SET NX}).
     * Stores the value only when the key does not exist.
     *
     * @param key   key
     * @param value value
     * @param ttl   expiry
     * @return {@code true} when stored
     */
    boolean putIfAbsent(String key, String value, Duration ttl);

    /**
     * 값을 저장한다 (덮어쓰기).
     * Stores (overwrites) a value.
     *
     * @param key   key
     * @param value value
     * @param ttl   expiry
     */
    void put(String key, String value, Duration ttl);

    /**
     * 값을 읽는다.
     * Reads a value.
     *
     * @param key key
     * @return the value, if present
     */
    Optional<String> get(String key);

    /**
     * 키를 지운다.
     * Deletes a key.
     *
     * @param key key
     */
    void delete(String key);

    /**
     * 남은 만료 시간.
     * Remaining time to live.
     *
     * @param key key
     * @return remaining time, {@link Duration#ZERO} when missing or without expiry
     */
    Duration timeToLive(String key);

    /**
     * 값이 같을 때만 지운다 (원자적).
     * Deletes the key only while it still holds the expected value, in one step: an owner never deletes a key that
     * expired and was then taken by someone else (review N-07).
     *
     * @param key      key
     * @param expected the owner's value
     * @return {@code true} when deleted
     */
    boolean deleteIfEquals(String key, String expected);

    /**
     * 값이 같을 때만 만료 시간을 다시 건다 (원자적).
     * Sets a new expiry only while the key still holds the expected value, in one step: an owner keeps its key
     * alive while it works (review N-07).
     *
     * @param key      key
     * @param expected the owner's value
     * @param ttl      new expiry
     * @return {@code true} when the key held the value
     */
    boolean expireIfEquals(String key, String expected, Duration ttl);
}
