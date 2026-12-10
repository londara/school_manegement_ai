package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import kh.sms.communication.telegram.TelegramProperties;
import kh.sms.communication.telegram.TelegramRateLimiter;
import kh.sms.shared.redis.InMemoryFastStore;
import org.junit.jupiter.api.Test;

/**
 * 봇별 초당 한도와 대화별 간격.
 * Per-bot budget per second and per-chat gap.
 */
// req: S6-T03, ADR-010
class TelegramRateLimiterTest {

    private static TelegramProperties properties(int perSecond, Duration perChat) {
        return new TelegramProperties("http://x", List.of(), null, perSecond, perChat, 16, 50, Duration.ofMinutes(2),
                6, Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofSeconds(10), Duration.ofMillis(500),
                new TelegramProperties.Mock(false, 0, 100));
    }

    private static TelegramRateLimiter limiter(int perSecond, String at) {
        return new TelegramRateLimiter(new InMemoryFastStore(), properties(perSecond, Duration.ofSeconds(1)),
                Clock.fixed(Instant.parse(at), ZoneOffset.UTC));
    }

    @Test
    void theBudgetIsSpreadOver200msSlots() {
        InMemoryFastStore store = new InMemoryFastStore();
        TelegramProperties p = properties(10, Duration.ofSeconds(1));   // 2 per 200 ms slot
        TelegramRateLimiter at250 = new TelegramRateLimiter(store, p,
                Clock.fixed(Instant.parse("2031-01-01T00:00:00.250Z"), ZoneOffset.UTC));
        assertThat(at250.acquire(1)).isZero();
        assertThat(at250.acquire(1)).isZero();
        // the 3rd in the slot .200–.400 waits for the next slot (150 ms from .250), not for the next second
        assertThat(at250.acquire(1)).isEqualTo(Duration.ofMillis(150));
        assertThat(at250.acquire(2)).as("another bot has its own budget").isZero();
        TelegramRateLimiter at400 = new TelegramRateLimiter(store, p,
                Clock.fixed(Instant.parse("2031-01-01T00:00:00.400Z"), ZoneOffset.UTC));
        assertThat(at400.acquire(1)).isZero();
    }

    @Test
    void neverMoreThanTheBudgetInOneSecondPerBot() {
        // 3 a second: one per slot, and the 4th slot of the second waits for the next second
        InMemoryFastStore store = new InMemoryFastStore();
        TelegramProperties p = properties(3, Duration.ofSeconds(1));
        for (String at : List.of("00.000", "00.200", "00.400")) {
            assertThat(new TelegramRateLimiter(store, p, Clock.fixed(Instant.parse("2031-01-01T00:00:" + at + "Z"),
                    ZoneOffset.UTC)).acquire(1)).isZero();
        }
        assertThat(new TelegramRateLimiter(store, p, Clock.fixed(Instant.parse("2031-01-01T00:00:00.600Z"),
                ZoneOffset.UTC)).acquire(1)).isEqualTo(Duration.ofMillis(400));
        assertThat(limiter(3, "2031-01-01T00:00:00.600Z").acquire(1)).as("a fresh store").isZero();
    }

    @Test
    void oneMessagePerChatWithinTheGap() {
        TelegramRateLimiter limiter = new TelegramRateLimiter(new InMemoryFastStore(),
                properties(30, Duration.ofSeconds(30)), Clock.systemUTC());

        assertThat(limiter.tryChat(1, 42)).isTrue();
        assertThat(limiter.tryChat(1, 42)).isFalse();
        assertThat(limiter.tryChat(1, 43)).isTrue();
        assertThat(limiter.tryChat(2, 42)).as("per bot").isTrue();
    }

    @Test
    void retryDelayDoublesUpToTheMaximum() {
        TelegramProperties p = properties(30, Duration.ofSeconds(1));
        assertThat(p.retryDelay(1)).isEqualTo(Duration.ofSeconds(15));
        assertThat(p.retryDelay(2)).isEqualTo(Duration.ofSeconds(30));
        assertThat(p.retryDelay(20)).isEqualTo(Duration.ofMinutes(30));
        assertThat(new TelegramProperties.Bot(1, "secret-token", "bot", "secret").toString())
                .doesNotContain("secret");
    }
}
