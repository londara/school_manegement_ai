package kh.sms.communication.telegram;

import java.time.Clock;
import java.time.Duration;
import kh.sms.shared.redis.FastStore;
import org.springframework.stereotype.Component;

/**
 * 봇별 전송 속도 제한 (모든 프로세스 합계).
 * Keeps each bot under Telegram's limits over all worker processes (ADR-010).
 *
 * <p>Per bot: a counter per wall-clock second in Redis ({@code INCR} with a 2-second expiry), so all processes
 * together send at most {@code ratePerSecond} messages a second. Per chat: one message per
 * {@code perChatInterval} ({@code SET NX} with expiry). If Redis is down the in-memory fallback limits each
 * process on its own — the worst case is a few 429 answers, which the sender handles (never lost messages).
 */
// req: ADR-007 #6, ADR-010, TM-017
@Component
public class TelegramRateLimiter {

    private final FastStore store;
    private final TelegramProperties properties;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the limiter.
     *
     * @param store      Redis (in-memory fallback)
     * @param properties limits
     * @param clock      clock
     */
    public TelegramRateLimiter(FastStore store, TelegramProperties properties, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 이번 초에 한 통을 보낼 수 있으면 0, 아니면 다음 초까지 기다릴 시간.
     * Takes one send from the bot's budget for this second.
     *
     * @param bot bot number
     * @return {@link Duration#ZERO} when allowed now, else how long to wait for the next second
     */
    // req: ADR-010 (≤ ~30 / s per bot)
    public Duration acquire(int bot) {
        long nowMs = clock.millis();
        long second = nowMs / 1000;
        long count = store.increment("tg:rate:" + bot + ":" + second, Duration.ofSeconds(2));
        if (count <= properties.ratePerSecond()) {
            return Duration.ZERO;
        }
        return Duration.ofMillis(Math.max(1, (second + 1) * 1000 - nowMs));
    }

    /**
     * 이 대화에 지금 보내도 되는지 (대화당 간격).
     * Tells whether this chat may get a message now; marks it when it may.
     *
     * @param bot    bot number
     * @param chatId chat
     * @return {@code true} when the chat had no message within {@code perChatInterval}
     */
    // req: ADR-010 (~1 / s per chat)
    public boolean tryChat(int bot, long chatId) {
        return store.putIfAbsent("tg:chat:" + bot + ":" + chatId, "1", properties.perChatInterval());
    }

    /**
     * 대화의 간격을 지금부터 다시 센다 (전체 한도를 기다린 뒤 보낼 때).
     * Restarts the chat's interval from now (the send waited for the bot's budget after {@link #tryChat}).
     *
     * @param bot    bot number
     * @param chatId chat
     */
    // req: ADR-010 (~1 / s per chat)
    public void markChat(int bot, long chatId) {
        store.put("tg:chat:" + bot + ":" + chatId, "1", properties.perChatInterval());
    }
}
