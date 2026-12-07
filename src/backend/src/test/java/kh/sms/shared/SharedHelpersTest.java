package kh.sms.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.RoleGrant;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.RateLimiter;
import org.junit.jupiter.api.Test;

/**
 * 공통 도우미 단위 테스트.
 * Unit tests of shared helpers: in-memory store, rate limiter, cursor, scope, CSV split.
 */
// req: NFR-AVAIL-04, NFR-SEC-RATE, API §5, BR-050
class SharedHelpersTest {

    @Test
    void inMemoryStoreCountsExpiresAndPutsIfAbsent() throws Exception {
        InMemoryFastStore store = new InMemoryFastStore();
        assertThat(store.increment("k", Duration.ofMillis(50))).isEqualTo(1);
        assertThat(store.increment("k", Duration.ofMillis(50))).isEqualTo(2);
        assertThat(store.timeToLive("k")).isPositive();
        Thread.sleep(80);
        assertThat(store.increment("k", Duration.ofMinutes(1))).isEqualTo(1);
        assertThat(store.putIfAbsent("p", "a", Duration.ofMinutes(1))).isTrue();
        assertThat(store.putIfAbsent("p", "b", Duration.ofMinutes(1))).isFalse();
        assertThat(store.get("p")).contains("a");
        store.delete("p");
        assertThat(store.get("p")).isEmpty();
        assertThat(store.timeToLive("missing")).isZero();
    }

    @Test
    void rateLimiterAllowsUpToTheLimit() {
        RateLimiter limiter = new RateLimiter(new InMemoryFastStore());
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.check("x", 3, Duration.ofMinutes(1))).isEmpty();
        }
        assertThat(limiter.check("x", 3, Duration.ofMinutes(1))).isPresent();
        assertThatThrownBy(() -> limiter.enforce("x", 3, Duration.ofMinutes(1)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).headers()).containsKey("Retry-After"));
    }

    @Test
    void cursorRoundTripAndLimits() {
        assertThat(Cursor.decode(Cursor.encode(12345L))).isEqualTo(12345L);
        assertThat(Cursor.decode(null)).isZero();
        assertThat(Cursor.limit(null)).isEqualTo(50);
        assertThatThrownBy(() -> Cursor.limit(201)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Cursor.decode("%%%")).isInstanceOf(ApiException.class);
        var page = Cursor.page(List.of(1L, 2L, 3L), 2, v -> v);
        assertThat(page.items()).containsExactly(1L, 2L);
        assertThat(page.page().hasMore()).isTrue();
        assertThat(Cursor.decode(page.page().nextCursor())).isEqualTo(2L);
    }

    @Test
    void scopeCombinesRoles() {
        AccessScope scope = AccessScope.of(List.of(new RoleGrant("TEACHER", "SCHOOL", 5L),
                new RoleGrant("DISTRICT_OFFICER", "DISTRICT", 7L), new RoleGrant("PARENT", "SELF", null)));
        assertThat(scope.all()).isFalse();
        assertThat(scope.covers(5, 1, 1)).isTrue();
        assertThat(scope.covers(6, 7, 1)).isTrue();
        assertThat(scope.covers(6, 8, 1)).isFalse();
        assertThat(AccessScope.of(List.of(new RoleGrant("SUPER_ADMIN", "SYSTEM", null))).all()).isTrue();
        assertThat(AccessScope.of(List.of(new RoleGrant("PARENT", "SELF", null))).isEmpty()).isTrue();
        assertThat(AccessScope.ALL.schoolIds()).isEqualTo(Set.of());
    }
}
