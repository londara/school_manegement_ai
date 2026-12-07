package kh.sms.shared.cache;

import java.time.Duration;

/**
 * 모듈이 등록하는 캐시 정의 (이름, 유효 시간, 값 타입 → JSON 직렬화).
 * A cache that a module registers: name, time to live and value type (stored as JSON in Redis).
 *
 * @param name      cache name
 * @param ttl       time to live
 * @param valueType type of the cached values
 */
// req: API §6.3, ADR-003 #7
public record CacheSpec(String name, Duration ttl, Class<?> valueType) {
}
