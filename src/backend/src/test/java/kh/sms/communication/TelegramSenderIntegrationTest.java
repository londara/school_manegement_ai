package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import kh.sms.communication.notify.MessageKind;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.communication.notify.NotificationRepository.NewMessage;
import io.micrometer.core.instrument.MeterRegistry;
import kh.sms.communication.telegram.TelegramClient;
import kh.sms.communication.telegram.TelegramProperties;
import kh.sms.communication.telegram.TelegramRateLimiter;
import kh.sms.communication.telegram.TelegramSender;
import kh.sms.shared.config.AppProperties;
import org.mockito.Mockito;
import kh.sms.shared.db.SystemScope;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.RecordingTelegramClient;
import kh.sms.support.RecordingTelegramClient.SentMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 텔레그램 발송기: 우선순위, 지연, 재시도, 차단, 중복 방지.
 * Telegram sender: priority order, delayed messages, Telegram's 429, back-off, blocked chats, dedupe, secrets.
 */
// req: S6-T03, ADR-007 #6, ADR-010, NFR-AVAIL-04
@SpringBootTest(properties = {
    // the in-memory limits use real time while this test freezes the clock: keep them out of the way here
    // (TelegramRateLimiterTest checks the limits themselves)
    "app.telegram.per-chat-interval=1ms", "app.telegram.rate-per-second=1000", "app.telegram.max-attempts=2"})
@ActiveProfiles("test")
class TelegramSenderIntegrationTest {

    /** A clock the test can move forward. */
    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2031-03-02T01:00:00Z"));

        void advance(Duration d) {
            now.updateAndGet(i -> i.plus(d));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private NotificationRepository repository;
    @Autowired
    private TelegramSender sender;
    @Autowired
    private RecordingTelegramClient telegram;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private MutableClock clock;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private TelegramRateLimiter limiter;
    @Autowired
    private TelegramProperties properties;
    @Autowired
    private AppProperties app;
    @Autowired
    private MeterRegistry meters;

    private long alice;
    private long bob;
    private long carol;

    @BeforeEach
    void setUp() {
        store.clear();
        telegram.reset();
        jdbc.sql("delete from notifications").update();
        alice = user("tg.alice", 9001L, 1);
        bob = user("tg.bob", 9002L, 1);
        carol = user("tg.carol", 9003L, 2);   // linked through bot 2
    }

    private long user(String name, Long chat, int bot) {
        jdbc.sql("delete from users where username = ?").param(name).update();
        jdbc.sql("insert into users (username, password_hash, display_name, telegram_chat_id, telegram_bot) "
                + "values (?, 'x', 'u', ?, ?)").params(name, chat, bot).update();
        return jdbc.sql("select id from users where username = ?").param(name).query(Long.class).single();
    }

    private boolean queue(Long user, Long chat, MessageKind kind, String text, String key, Instant after) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        return SystemScope.run(() -> tx.execute(s -> repository.queueTelegram(
                new NewMessage(user, chat, 1, kind, text, null, null, key, after))));
    }

    private String status(String key) {
        return jdbc.sql("select status from notifications where dedupe_key = ?").param(key).query(String.class).single();
    }

    /**
     * The per-chat gap is kept in the fast store in real time, while this test freezes the app clock: after moving
     * the clock forward, forget the gaps, or a fast machine is still inside the 1 ms gap and the message waits again
     * (the full suite failed by timing).
     */
    private void forgetChatGaps() {
        store.clear();
    }

    private List<String> texts() {
        return telegram.sent().stream().map(SentMessage::text).toList();
    }

    @Test
    void sendsMostUrgentFirstAndQueuesEachKeyOnce() {
        queue(alice, null, MessageKind.ANNOUNCEMENT, "announcement", "k-ann", null);
        queue(bob, null, MessageKind.RESULTS_READY, "results", "k-res", null);
        queue(alice, null, MessageKind.ABSENCE_ALERT, "absence", "k-abs", null);
        queue(null, 7777L, MessageKind.BOT_REPLY, "reply", "k-reply", null);
        // the same alert again (a job that ran twice): nothing new
        assertThat(queue(alice, null, MessageKind.ABSENCE_ALERT, "absence again", "k-abs", null)).isFalse();

        assertThat(sender.runPending()).isEqualTo(4);
        // most urgent first; Alice's second message may wait for the per-chat gap (1 ms of real time here, so
        // whether it waits depends on the machine's speed: only the order is checked)
        assertThat(texts()).startsWith("reply", "absence", "results");
        clock.advance(Duration.ofSeconds(1));
        forgetChatGaps();
        sender.runPending();

        assertThat(texts()).containsExactly("reply", "absence", "results", "announcement");
        assertThat(telegram.sent()).extracting(SentMessage::chatId).containsExactly(7777L, 9001L, 9002L, 9001L);
        assertThat(status("k-abs")).isEqualTo("SENT");
        assertThat(sender.runPending()).isZero();
    }

    @Test
    void waitsUntilTheMessageIsDue() {
        queue(alice, null, MessageKind.ABSENCE_ALERT, "absence", "k-later", clock.instant().plus(Duration.ofMinutes(30)));

        assertThat(sender.runPending()).isZero();
        clock.advance(Duration.ofMinutes(31));
        assertThat(sender.runPending()).isEqualTo(1);
        assertThat(texts()).containsExactly("absence");
    }

    @Test
    void pausesTheBotWhenTelegramSaysTooManyAndDoesNotCountTheTry() {
        queue(alice, null, MessageKind.RESULTS_READY, "results", "k-429", null);
        telegram.answerNext(new TelegramClient.RetryAfter(Duration.ofSeconds(5)));

        sender.runPending();
        assertThat(status("k-429")).isEqualTo("PENDING");
        assertThat(jdbc.sql("select attempts from notifications where dedupe_key = 'k-429'").query(Integer.class)
                .single()).isZero();
        // paused: nothing is tried before retry_after
        clock.advance(Duration.ofSeconds(4));
        assertThat(sender.runPending()).isZero();
        clock.advance(Duration.ofSeconds(2));
        assertThat(sender.runPending()).isEqualTo(1);
        assertThat(status("k-429")).isEqualTo("SENT");
    }

    @Test
    void retriesTemporaryFailuresWithBackOffThenGivesUp() {
        queue(alice, null, MessageKind.ABSENCE_ALERT, "a", "k-flaky", null);
        queue(bob, null, MessageKind.ABSENCE_ALERT, "b", "k-down", null);
        telegram.answerNext(new TelegramClient.Failed("502 Bad Gateway"), new TelegramClient.Failed("timeout"));

        sender.runPending();
        assertThat(status("k-flaky")).isEqualTo("PENDING");
        assertThat(sender.runPending()).as("back-off: not before 15 s").isZero();
        clock.advance(Duration.ofSeconds(16));
        forgetChatGaps();
        telegram.answerNext(new TelegramClient.Failed("502 Bad Gateway"));
        sender.runPending();
        // max-attempts=2: the first message failed twice → FAILED; the second got through on its second try
        assertThat(status("k-flaky")).isEqualTo("FAILED");
        assertThat(status("k-down")).isEqualTo("SENT");
        assertThat(jdbc.sql("select last_error from notifications where dedupe_key = 'k-flaky'").query(String.class)
                .single()).isEqualTo("502 Bad Gateway");
    }

    @Test
    void aChatThatBlockedTheBotIsUnlinkedAndItsMessagesCancelled() {
        queue(alice, null, MessageKind.ABSENCE_ALERT, "absence", "k-blocked", null);
        queue(alice, null, MessageKind.ANNOUNCEMENT, "news", "k-blocked-2", null);
        // a blocked chat answers 403 to every message already on its way
        telegram.answerNext(new TelegramClient.Blocked("403 Forbidden: bot was blocked by the user"),
                new TelegramClient.Blocked("403 Forbidden: bot was blocked by the user"));

        sender.runPending();

        assertThat(status("k-blocked")).isEqualTo("CANCELLED");
        assertThat(status("k-blocked-2")).isEqualTo("CANCELLED");
        assertThat(jdbc.sql("select telegram_chat_id from users where id = ?").param(alice).query(Long.class).optional())
                .isEmpty();
        assertThat(telegram.sent()).isEmpty();
    }

    @Test
    void nothingIsSentToAChatNoLongerLinkedOrLinkedToAnotherBot() {
        queue(bob, null, MessageKind.RESULTS_READY, "results", "k-unlinked", null);
        queue(carol, null, MessageKind.RESULTS_READY, "results", "k-other-bot", null);
        jdbc.sql("update users set telegram_chat_id = null where id = ?").param(bob).update();

        sender.runPending();

        assertThat(status("k-unlinked")).isEqualTo("CANCELLED");
        assertThat(status("k-other-bot")).isEqualTo("CANCELLED");
        assertThat(telegram.sent()).isEmpty();
    }

    // req: release review CX-3-03 — an account disabled after the message was queued gets nothing more
    @Test
    void nothingIsSentToADisabledAccount() {
        queue(alice, null, MessageKind.RESULTS_READY, "results", "k-disabled", null);
        jdbc.sql("update users set is_active = false where id = ?").param(alice).update();

        sender.runPending();

        assertThat(status("k-disabled")).isEqualTo("CANCELLED");
        assertThat(telegram.sent()).isEmpty();
    }

    @Test
    void aRejectedMessageFailsAtOnceAndCodesAreNotKept() {
        queue(alice, null, MessageKind.ANNOUNCEMENT, "x", "k-bad", null);
        queue(bob, null, MessageKind.PASSWORD_RESET_CODE, "Your code: 123456", "k-code", null);
        // the code (priority 0) goes first
        telegram.answerNext(new TelegramClient.Sent(), new TelegramClient.Rejected("400 Bad Request: message is too long"));

        sender.runPending();

        assertThat(status("k-bad")).isEqualTo("FAILED");
        assertThat(status("k-code")).isEqualTo("SENT");
        assertThat(texts()).containsExactly("Your code: 123456");
        assertThat(jdbc.sql("select message from notifications where dedupe_key = 'k-code'").query(String.class)
                .optional()).as("the code is not kept once sent").isEmpty();
    }

    @Test
    void theBackgroundSenderClaimsAndSendsUntilStopped() throws InterruptedException {
        // the test context keeps its sender off; a second one with the loop on, on the same beans
        TelegramProperties on = Mockito.spy(properties);
        Mockito.doReturn(true).when(on).senderEnabled();
        Mockito.doReturn(Duration.ofMillis(20)).when(on).pollInterval();
        TelegramSender running = new TelegramSender(repository, telegram, limiter, on, app, meters, clock);
        queue(alice, null, MessageKind.ANNOUNCEMENT, "from the loop", "k-loop", null);

        running.start();
        try {
            assertThat(running.isRunning()).isTrue();
            long until = System.currentTimeMillis() + 10_000;
            while (!"SENT".equals(status("k-loop")) && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
        } finally {
            running.stop();
        }

        assertThat(status("k-loop")).isEqualTo("SENT");
        assertThat(texts()).containsExactly("from the loop");
        assertThat(running.isRunning()).isFalse();
    }
}
