package kh.sms.shared.redis;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 키-값 저장소 선택: {@code app.redis.enabled} (기본 true) 이면 Redis, 아니면 메모리.
 * Chooses the store: Redis when {@code app.redis.enabled} (default true), otherwise in-memory (tests).
 */
// req: ADR-003, NFR-AVAIL-04
@Configuration(proxyBeanMethods = false)
public class FastStoreConfig {

    /**
     * Redis 저장소 (메모리 대체 포함).
     * Redis store with in-memory fallback.
     *
     * @param redis Redis template
     * @return the store
     */
    @Bean
    @ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true", matchIfMissing = true)
    public FastStore redisFastStore(StringRedisTemplate redis) {
        return new RedisFastStore(redis, new InMemoryFastStore());
    }

    /**
     * 메모리 저장소 (Redis 미사용 시).
     * In-memory store when Redis is disabled.
     *
     * @return the store
     */
    @Bean
    @ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false")
    public InMemoryFastStore inMemoryFastStore() {
        return new InMemoryFastStore();
    }
}
