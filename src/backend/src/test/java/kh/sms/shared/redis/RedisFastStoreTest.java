package kh.sms.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Redis 저장소: 정상 동작과 Redis 장애 시 메모리 대체.
 * Redis store: normal operation, and fallback to memory when Redis is down (NFR-AVAIL-04).
 */
// req: NFR-AVAIL-04, ADR-003 #7
class RedisFastStoreTest {

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate working() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(7L);
        when(ops.setIfAbsent(eq("k"), eq("v"), any(Duration.class))).thenReturn(true);
        when(ops.get("k")).thenReturn("v");
        when(redis.getExpire("k", TimeUnit.MILLISECONDS)).thenReturn(1500L);
        when(redis.getExpire("none", TimeUnit.MILLISECONDS)).thenReturn(-2L);
        return redis;
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate broken() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisConnectionFailureException down = new RedisConnectionFailureException("down");
        when(redis.opsForValue()).thenThrow(down);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenThrow(down);
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenThrow(down);
        when(redis.getExpire(anyString(), any(TimeUnit.class))).thenThrow(down);
        when(redis.delete(anyString())).thenThrow(down);
        return redis;
    }

    @Test
    void usesRedisWhenAvailable() {
        RedisFastStore store = new RedisFastStore(working(), new InMemoryFastStore());
        assertThat(store.increment("k", Duration.ofMinutes(1))).isEqualTo(7);
        assertThat(store.putIfAbsent("k", "v", Duration.ofMinutes(1))).isTrue();
        assertThat(store.get("k")).contains("v");
        assertThat(store.timeToLive("k")).isEqualTo(Duration.ofMillis(1500));
        assertThat(store.timeToLive("none")).isZero();
        store.put("k", "v", Duration.ofMinutes(1));
        store.delete("k");
    }

    @Test
    void fallsBackToMemoryWhenRedisIsDown() {
        RedisFastStore store = new RedisFastStore(broken(), new InMemoryFastStore());
        assertThat(store.increment("c", Duration.ofMinutes(1))).isEqualTo(1);
        assertThat(store.increment("c", Duration.ofMinutes(1))).isEqualTo(2);
        assertThat(store.putIfAbsent("p", "a", Duration.ofMinutes(1))).isTrue();
        assertThat(store.putIfAbsent("p", "b", Duration.ofMinutes(1))).isFalse();
        store.put("q", "x", Duration.ofMinutes(1));
        assertThat(store.get("q")).contains("x");
        assertThat(store.timeToLive("c")).isPositive();
        store.delete("q");
        assertThat(store.get("q")).isEmpty();
        // N-07: compare-and-delete and compare-and-expire also work from memory
        store.put("lock", "41", Duration.ofMinutes(1));
        assertThat(store.expireIfEquals("lock", "40", Duration.ofMinutes(5))).isFalse();
        assertThat(store.expireIfEquals("lock", "41", Duration.ofMinutes(5))).isTrue();
        assertThat(store.timeToLive("lock")).isGreaterThan(Duration.ofMinutes(4));
        assertThat(store.deleteIfEquals("lock", "40")).isFalse();
        assertThat(store.get("lock")).contains("41");
        assertThat(store.deleteIfEquals("lock", "41")).isTrue();
        assertThat(store.get("lock")).isEmpty();
    }

    // req: N-07
    @Test
    void compareAndSetRunAsOneRedisScript() {
        StringRedisTemplate redis = working();
        when(redis.execute(any(RedisScript.class), eq(java.util.List.of("mine")), eq("7"))).thenReturn(1L);
        when(redis.execute(any(RedisScript.class), eq(java.util.List.of("mine")), eq("8"))).thenReturn(0L);
        when(redis.execute(any(RedisScript.class), eq(java.util.List.of("mine")), eq("7"), eq("60000")))
                .thenReturn(1L);
        RedisFastStore store = new RedisFastStore(redis, new InMemoryFastStore());
        assertThat(store.deleteIfEquals("mine", "7")).isTrue();
        assertThat(store.deleteIfEquals("mine", "8")).isFalse();
        assertThat(store.expireIfEquals("mine", "7", Duration.ofMinutes(1))).isTrue();
    }

    @Test
    void anExpiredKeyIsNeitherDeletedNorRenewed() throws InterruptedException {
        InMemoryFastStore store = new InMemoryFastStore();
        store.put("gone", "1", Duration.ofMillis(1));
        Thread.sleep(5);
        assertThat(store.expireIfEquals("gone", "1", Duration.ofMinutes(1))).isFalse();
        assertThat(store.deleteIfEquals("gone", "1")).isFalse();
        assertThat(store.get("gone")).isEmpty();
    }
}
