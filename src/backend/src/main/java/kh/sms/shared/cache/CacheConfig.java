package kh.sms.shared.cache;

import java.time.Duration;
import java.util.List;
import kh.sms.shared.security.RoleCatalog;
import kh.sms.shared.security.RoleCatalogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * 캐시 설정: Redis (JSON 값), Redis 장애 시 DB로 진행 (오류는 로그만).
 * Cache setup: Redis with JSON values; on Redis errors the call goes to the database and the error is
 * only logged (NFR-AVAIL-04). Tests use an in-memory cache ({@code app.redis.enabled=false}).
 */
// req: ADR-003 #7, API §6.3, NFR-AVAIL-04
@Configuration(proxyBeanMethods = false)
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    private static final Logger LOG = LoggerFactory.getLogger(CacheConfig.class);

    /**
     * 공통 캐시 정의 (역할 카탈로그 15분).
     * Shared cache definitions (role catalog: 15 minutes).
     *
     * @return the spec
     */
    @Bean
    public CacheSpec roleCatalogCache() {
        return new CacheSpec(RoleCatalogService.CACHE, Duration.ofMinutes(15), RoleCatalog.class);
    }

    /**
     * Redis 캐시 관리자.
     * Redis cache manager.
     *
     * @param connectionFactory Redis connection factory
     * @param specs             caches registered by the modules
     * @return the cache manager
     */
    @Bean
    @ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true", matchIfMissing = true)
    public CacheManager cacheManager(RedisConnectionFactory connectionFactory, List<CacheSpec> specs) {
        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofHours(24))
                .disableCachingNullValues()
                .prefixCacheNameWith("sms:cache:");
        // S5-T13: immediate writes. By default (Spring Data Redis 4) an eviction is sent asynchronously with UNLINK and
        // not waited for: a read right after the commit could still get the old entry, and on Redis < 4 (the Windows
        // service of developer PCs) UNLINK fails silently, so changed lists stayed stale for their whole TTL. With
        // immediate writes evict / clear are a DEL that has finished when the call returns.
        RedisCacheManager.RedisCacheManagerBuilder builder = RedisCacheManager
                .builder(RedisCacheWriter.create(connectionFactory, writer -> writer.immediateWrites()))
                .cacheDefaults(base);
        for (CacheSpec spec : specs) {
            builder.withCacheConfiguration(spec.name(), base.entryTtl(spec.ttl())
                    .serializeValuesWith(SerializationPair.fromSerializer(serializer(spec.valueType()))));
        }
        return builder.build();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static JacksonJsonRedisSerializer<Object> serializer(Class<?> type) {
        return new JacksonJsonRedisSerializer(type);
    }

    /**
     * 메모리 캐시 관리자 (Redis 미사용 시).
     * In-memory cache manager when Redis is disabled.
     *
     * @return the cache manager
     */
    @Bean
    @ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false")
    public CacheManager memoryCacheManager() {
        return new ConcurrentMapCacheManager();
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                LOG.warn("Cache get failed ({}), reading from the database", cache.getName());
            }

            @Override
            public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
                LOG.warn("Cache put failed ({})", cache.getName());
            }

            @Override
            public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                LOG.warn("Cache evict failed ({})", cache.getName());
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                LOG.warn("Cache clear failed ({})", cache.getName());
            }
        };
    }
}
