package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import kh.sms.communication.api.TelegramWebhookController;
import kh.sms.communication.telegram.TelegramProperties;
import kh.sms.jobs.JobQueue;
import kh.sms.shared.redis.InMemoryFastStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

/**
 * 웹훅: 대기열에 넣지 못한 업데이트는 다시 받을 수 있어야 한다.
 * The webhook forgets an update it could not queue, so Telegram's resend of it is handled (code review minor 5).
 */
// req: API-COM-08, ADR-010 #9, S6-T13 (code review minor 5)
class TelegramWebhookControllerTest {

    private static final String SECRET = "unit-secret";
    private static final String UPDATE = "{\"update_id\":77,\"message\":{\"message_id\":1,"
            + "\"chat\":{\"id\":4242,\"type\":\"private\"},\"text\":\"hello\"}}";

    private final JobQueue jobs = mock(JobQueue.class);
    private final InMemoryFastStore store = new InMemoryFastStore();
    private final JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    private TelegramWebhookController controller;

    @BeforeEach
    void setUp() {
        TelegramProperties properties = mock(TelegramProperties.class);
        TelegramProperties.Bot bot = mock(TelegramProperties.Bot.class);
        when(bot.webhookSecret()).thenReturn(SECRET);
        when(properties.bot(1)).thenReturn(Optional.of(bot));
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        controller = new TelegramWebhookController(properties, jobs, store, JsonMapper.builder().build(),
                transactions, jdbc);
    }

    @Test
    void anUpdateThatCouldNotBeQueuedIsTakenWhenTelegramSendsItAgain() {
        when(jobs.enqueueAt(anyString(), isNull(), any(), isNull()))
                .thenThrow(new DataAccessResourceFailureException("database down"))
                .thenReturn(1L);

        // the database is down: no 200, so Telegram will send the update again …
        assertThatThrownBy(() -> controller.update(1, SECRET, UPDATE))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(store.get("tg:update:1:77")).isEmpty();

        // … and the resend is queued, not dropped as "already seen"
        assertThat(controller.update(1, SECRET, UPDATE).getStatusCode().value()).isEqualTo(200);
        assertThat(store.get("tg:update:1:77")).isPresent();
        verify(jobs, times(2)).enqueueAt(anyString(), isNull(), any(), isNull());

        // a third copy after success is ignored
        controller.update(1, SECRET, UPDATE);
        verify(jobs, times(2)).enqueueAt(anyString(), isNull(), any(), isNull());
    }

    // req: CX-3-04
    @Test
    void anUpdateTheDatabaseHasSeenIsNotQueuedAgainEvenWhenRedisForgotIt() {
        // Redis lost the key (restart), but the database recorded the update with its job
        when(jdbc.sql(anyString()).param(any()).param(any()).update())
                .thenThrow(new DuplicateKeyException("uq_telegram_seen_updates"));
        assertThat(controller.update(1, SECRET, UPDATE).getStatusCode().value()).isEqualTo(200);
        verify(jobs, never()).enqueueAt(anyString(), isNull(), any(), isNull());
        assertThat(store.get("tg:update:1:77")).contains("dup");
    }
}
