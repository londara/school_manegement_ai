package kh.sms.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * 실제 Redis 캐시 삭제 테스트.
 * The Redis cache manager against a real Redis: an eviction (or clear) has finished when the call returns, also on
 * Redis 3 (developer PCs) where the default asynchronous UNLINK failed silently and changed class lists stayed
 * stale for an hour (found by E2E 11). Runs when SMS_TEST_REDIS_HOST is set (CI: Redis 8; this PC: Redis 3.0).
 */
// req: S5-T13, NFR-AVAIL-04, ADR-002
@EnabledIfEnvironmentVariable(named = "SMS_TEST_REDIS_HOST", matches = ".+")
class RedisCacheEvictionTest {

    private LettuceConnectionFactory factory;
    private Cache cache;

    @BeforeEach
    void setUp() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(System.getenv("SMS_TEST_REDIS_HOST"),
                Integer.parseInt(System.getenv().getOrDefault("SMS_TEST_REDIS_PORT", "6379")));
        config.setDatabase(9);   // a database no app on the machine uses
        factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        factory.start();
        CacheManager manager = new CacheConfig().cacheManager(factory,
                List.of(new CacheSpec("eviction-test", Duration.ofMinutes(1), String.class)));
        cache = manager.getCache("eviction-test");
    }

    @AfterEach
    void tearDown() {
        cache.clear();
        factory.destroy();
    }

    @Test
    void anEvictedEntryIsGoneAtOnce() {
        for (int i = 0; i < 20; i++) {
            cache.put("k" + i, "value " + i);
            assertThat(cache.get("k" + i, String.class)).isEqualTo("value " + i);
            cache.evict("k" + i);
            assertThat(cache.get("k" + i)).isNull();
        }
    }

    @Test
    void aClearedCacheIsEmptyAtOnce() {
        cache.put("a", "1");
        cache.put("b", "2");
        cache.clear();
        assertThat(cache.get("a")).isNull();
        assertThat(cache.get("b")).isNull();
    }
}
