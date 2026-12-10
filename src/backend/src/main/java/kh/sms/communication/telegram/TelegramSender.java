package kh.sms.communication.telegram;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.communication.notify.NotificationRepository.Claimed;
import kh.sms.shared.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 텔레그램 발송기: 기다리는 메시지를 우선순위대로 보낸다.
 * Telegram sender: sends waiting messages, most urgent first, within each bot's limits (ADR-010).
 *
 * <p>Runs in the worker process ({@code app.telegram.sender-enabled} overrides) for every bot that has a token.
 * Several worker pods can run it at once: claims use {@code SKIP LOCKED} and the rate limit is shared in Redis.
 * Outcomes: sent → SENT; 429 → the bot pauses for {@code retry_after} and the message waits (the try is not
 * counted); blocked / chat gone → the user is unlinked and their waiting messages cancelled; network or 5xx →
 * retried with back-off, FAILED after {@code maxAttempts}; other 4xx → FAILED. Logs carry message IDs and
 * outcomes only — never the text or the chat.
 */
// req: ADR-007 #6, ADR-010, NFR-AVAIL-04, TM-017
@Component
public class TelegramSender implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramSender.class);

    private final NotificationRepository repository;
    private final TelegramClient client;
    private final TelegramRateLimiter limiter;
    private final TelegramProperties properties;
    private final MeterRegistry meters;
    private final Clock clock;
    private final boolean enabled;
    private final Map<Integer, Instant> pausedUntil = new ConcurrentHashMap<>();

    private volatile boolean running;
    private Thread poller;
    private ExecutorService executor;
    private Semaphore permits;

    /**
     * 생성자.
     * Creates the sender.
     *
     * @param repository outbox
     * @param client     Bot API client
     * @param limiter    rate limits
     * @param properties settings
     * @param app        process type
     * @param meters     metrics (sent / retried / failed per bot)
     * @param clock      clock
     */
    public TelegramSender(NotificationRepository repository, TelegramClient client, TelegramRateLimiter limiter,
            TelegramProperties properties, AppProperties app, MeterRegistry meters, Clock clock) {
        this.repository = repository;
        this.client = client;
        this.limiter = limiter;
        this.properties = properties;
        this.meters = meters;
        this.clock = clock;
        this.enabled = properties.senderEnabled() != null ? properties.senderEnabled()
                : app.process() == AppProperties.ProcessType.WORKER;
    }

    private List<TelegramProperties.Bot> bots() {
        return properties.bots().stream().filter(TelegramProperties.Bot::configured).toList();
    }

    @Override
    public void start() {
        if (!enabled || running) {
            return;
        }
        if (bots().isEmpty()) {
            LOG.warn("Telegram sender: no bot token configured; messages wait in the outbox (NFR-AVAIL-04)");
            return;
        }
        running = true;
        executor = Executors.newVirtualThreadPerTaskExecutor();
        permits = new Semaphore(Math.max(1, properties.concurrency()));
        poller = Thread.ofPlatform().name("telegram-sender").daemon().start(this::loop);
        LOG.info("Telegram sender started for {} (concurrency {}, {} / s per bot)", bots(), properties.concurrency(),
                properties.ratePerSecond());
    }

    @Override
    public void stop() {
        running = false;
        if (poller != null) {
            poller.interrupt();
            try {
                // wait so no claim happens after stop returns (a claim in flight may swallow the interrupt)
                poller.join(TimeUnit.SECONDS.toMillis(15));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (executor != null) {
            executor.shutdown();
            try {
                // unfinished messages are tried again after the lease
                executor.awaitTermination(15, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        while (running) {
            try {
                int started = 0;
                for (TelegramProperties.Bot bot : bots()) {
                    if (paused(bot.id())) {
                        continue;
                    }
                    int free = permits.availablePermits();
                    if (free == 0) {
                        break;
                    }
                    List<Claimed> claimed = repository.claim(bot.id(), Math.min(free, properties.batchSize()),
                            properties.lease());
                    for (Claimed message : claimed) {
                        permits.acquire();
                        started++;
                        try {
                            executor.submit(() -> {
                                try {
                                    deliver(bot, message);
                                } finally {
                                    permits.release();
                                }
                            });
                        } catch (java.util.concurrent.RejectedExecutionException e) {
                            // stopping: the message is tried again after its lease
                            permits.release();
                            return;
                        }
                    }
                }
                if (started == 0) {
                    Thread.sleep(properties.pollInterval().toMillis());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                LOG.warn("Telegram sender: claiming failed; retrying", e);
                sleepQuietly(properties.pollInterval());
            }
        }
    }

    /**
     * 지금 보낼 차례인 메시지를 이 스레드에서 모두 보낸다 (테스트·운영 도구용).
     * Sends every due message on the calling thread until none is left (tests, operator tools).
     *
     * @return messages handled
     */
    public int runPending() {
        int count = 0;
        for (TelegramProperties.Bot bot : bots()) {
            List<Claimed> claimed;
            while (!paused(bot.id()) && !(claimed = repository.claim(bot.id(), properties.batchSize(),
                    properties.lease())).isEmpty()) {
                for (Claimed message : claimed) {
                    deliver(bot, message);
                    count++;
                }
            }
        }
        return count;
    }

    private boolean paused(int bot) {
        Instant until = pausedUntil.get(bot);
        return until != null && clock.instant().isBefore(until);
    }

    /**
     * 메시지 한 통을 보내고 결과를 기록한다.
     * Sends one claimed message and records the outcome.
     *
     * @param bot     sending bot
     * @param message the message
     */
    // req: ADR-010
    void deliver(TelegramProperties.Bot bot, Claimed message) {
        try {
            if (message.chatId() == null || message.message() == null) {
                // unlinked since it was queued (or a reset code already cleared): nothing to send
                repository.finish(message.id(), "CANCELLED", "not linked");
                count(bot, "cancelled");
                return;
            }
            // the bot's budget first, then the chat, right before the send: taking the chat first and then waiting
            // for the budget let the chat's 1 s mark run out during the wait, so another sender could write to the
            // same chat at the same moment (S6-T11 smoke: gap 0 ms). A message turned back for its chat costs one
            // bot slot; accepted (code review minor 4)
            Duration wait;
            while (!(wait = limiter.acquire(bot.id())).isZero()) {
                Thread.sleep(wait.toMillis());
            }
            if (!limiter.tryChat(bot.id(), message.chatId())) {
                repository.retryAt(message.id(), clock.instant().plus(properties.perChatInterval()), null, false);
                return;
            }
            TelegramClient.SendResult result = client.send(bot, message.chatId(), message.message());
            switch (result) {
                case TelegramClient.Sent s -> {
                    repository.markSent(message.id());
                    count(bot, "sent");
                }
                case TelegramClient.RetryAfter r -> {
                    Instant until = clock.instant().plus(r.delay());
                    pausedUntil.merge(bot.id(), until, (a, b) -> a.isAfter(b) ? a : b);
                    repository.retryAt(message.id(), until, "429 retry after " + r.delay().toSeconds() + "s", false);
                    LOG.warn("Telegram bot {} rate limited by Telegram for {} s", bot.id(), r.delay().toSeconds());
                    count(bot, "rate_limited");
                }
                case TelegramClient.Blocked b -> {
                    if (message.userId() != null && repository.unlinkBlocked(message.userId(), message.chatId())) {
                        LOG.info("Telegram: user {} unlinked (chat refused: {})", message.userId(), b.reason());
                    }
                    repository.finish(message.id(), "CANCELLED", b.reason());
                    count(bot, "blocked");
                }
                case TelegramClient.Failed f -> {
                    if (message.attempts() >= properties.maxAttempts()) {
                        repository.finish(message.id(), "FAILED", f.reason());
                        LOG.warn("Telegram message {} failed after {} tries: {}", message.id(), message.attempts(),
                                f.reason());
                        count(bot, "failed");
                    } else {
                        repository.retryAt(message.id(), clock.instant().plus(properties.retryDelay(message.attempts())),
                                f.reason(), true);
                        count(bot, "retried");
                    }
                }
                case TelegramClient.Rejected r -> {
                    repository.finish(message.id(), "FAILED", r.reason());
                    LOG.warn("Telegram message {} rejected: {}", message.id(), r.reason());
                    count(bot, "failed");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // database down etc.: the lease runs out and the message is tried again
            LOG.warn("Telegram message {}: recording the outcome failed", message.id(), e);
        }
    }

    private void count(TelegramProperties.Bot bot, String outcome) {
        meters.counter("sms.telegram.messages", "bot", Integer.toString(bot.id()), "outcome", outcome).increment();
    }

    private static void sleepQuietly(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
