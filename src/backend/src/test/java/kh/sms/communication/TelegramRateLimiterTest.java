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

    @Test
    void neverMoreThanTheBudgetInOneSecondPerBot() {
        Clock clock = Clock.fixed(Instant.parse("2031-01-01T00:00:00.250Z"), ZoneOffset.UTC);
        TelegramRateLimiter limiter = new TelegramRateLimiter(new InMemoryFastStore(), properties(3, Duration.ofSeconds(1)),
                clock);

        assertThat(limiter.acquire(1)).isZero();
        assertThat(limiter.acquire(1)).isZero();
        assertThat(limiter.acquire(1)).isZero();
        // the 4th in the same second waits for the next second (750 ms from .250)
        assertThat(limiter.acquire(1)).isEqualTo(Duration.ofMillis(750));
        // another bot has its own budget
        assertThat(limiter.acquire(2)).isZero();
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
