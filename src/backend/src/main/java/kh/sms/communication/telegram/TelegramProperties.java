package kh.sms.communication.telegram;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 텔레그램 봇 설정 ({@code app.telegram.*}, ADR-010).
 * Telegram bot settings ({@code app.telegram.*}, ADR-010).
 *
 * <p>Bot tokens and webhook secrets come only from the secret store / environment
 * ({@code APP_TELEGRAM_BOTS_0_TOKEN}, {@code APP_TELEGRAM_BOTS_0_WEBHOOK_SECRET}, …), never from files. A bot
 * without a token sends nothing: its messages wait in {@code notifications} (NFR-AVAIL-04). Development, CI and
 * load tests point {@code apiBaseUrl} at the mock Bot API ({@code mock.enabled}).
 *
 * @param apiBaseUrl      Bot API address ({@code https://api.telegram.org}; the mock: {@code http://localhost:8080/mock-telegram})
 * @param bots            the bots; one for the pilot (PM 2026-12-09), more later, each for a group of schools
 * @param senderEnabled   run the sender in this process; {@code null} = only in the worker process
 * @param ratePerSecond   messages per second per bot over all processes (Telegram allows about 30)
 * @param perChatInterval shortest gap between two messages to the same chat (Telegram: about 1 per second)
 * @param concurrency     messages in flight at once per process (Bot API calls take 100–300 ms)
 * @param batchSize       messages one claim takes
 * @param lease           a claimed message is retried after this if its sender died
 * @param maxAttempts     tries before a message is FAILED
 * @param retryBase       first retry delay; doubles each try
 * @param retryMax        longest retry delay
 * @param timeout         connect and read timeout of one Bot API call
 * @param pollInterval    wait between claims when nothing is due
 * @param mock            the mock Bot API (never on production)
 */
// req: ADR-006 #8–10, ADR-007 #6, ADR-010, NFR-AVAIL-04
@ConfigurationProperties("app.telegram")
public record TelegramProperties(
        @DefaultValue("https://api.telegram.org") String apiBaseUrl,
        @DefaultValue List<Bot> bots,
        Boolean senderEnabled,
        @DefaultValue("25") int ratePerSecond,
        @DefaultValue("1s") Duration perChatInterval,
        @DefaultValue("16") int concurrency,
        @DefaultValue("50") int batchSize,
        @DefaultValue("2m") Duration lease,
        @DefaultValue("6") int maxAttempts,
        @DefaultValue("15s") Duration retryBase,
        @DefaultValue("30m") Duration retryMax,
        @DefaultValue("10s") Duration timeout,
        @DefaultValue("500ms") Duration pollInterval,
        @DefaultValue Mock mock) {

    /**
     * 봇 하나.
     * One bot.
     *
     * @param id            bot number stored on users and notifications (1 = the pilot bot)
     * @param token         Bot API token (secret)
     * @param username      bot username without {@code @}, for {@code t.me/<username>?start=<code>} links
     * @param webhookSecret value Telegram sends in {@code X-Telegram-Bot-Api-Secret-Token} (secret)
     */
    public record Bot(@DefaultValue("1") int id, String token, String username, String webhookSecret) {

        /**
         * 토큰이 있는지.
         * Tells whether the bot can send (has a token).
         *
         * @return {@code true} when a token is set
         */
        public boolean configured() {
            return token != null && !token.isBlank();
        }

        @Override
        public String toString() {
            // never print the token or the secret (logs, actuator)
            return "Bot[id=" + id + ", username=" + username + "]";
        }
    }

    /**
     * 모의 Bot API (개발·CI·부하 시험 전용).
     * The mock Bot API (development, CI and load tests only).
     *
     * @param enabled        expose {@code /mock-telegram/**} in this process
     * @param tooManyEvery   answer every n-th send with 429 {@code retry_after} (0 = never), to test back-off
     * @param keep           messages kept in memory for tests to read
     */
    public record Mock(@DefaultValue("false") boolean enabled, @DefaultValue("0") int tooManyEvery,
            @DefaultValue("10000") int keep) {
    }

    /**
     * 번호로 봇을 찾는다.
     * Finds a bot by its number.
     *
     * @param id bot number
     * @return the bot, if configured in this process
     */
    public Optional<Bot> bot(int id) {
        return bots.stream().filter(b -> b.id() == id).findFirst();
    }

    /**
     * 재시도 대기 시간 (지수 증가, 상한).
     * Delay before retry number {@code attempt} (exponential, capped).
     *
     * @param attempt tries made so far (1 = first try failed)
     * @return the delay
     */
    // req: ADR-007 #4
    public Duration retryDelay(int attempt) {
        long delay = retryBase.toMillis() << Math.min(Math.max(attempt - 1, 0), 20);
        return Duration.ofMillis(Math.min(delay, retryMax.toMillis()));
    }
}
