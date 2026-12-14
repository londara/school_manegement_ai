package kh.sms.communication.notify;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import kh.sms.shared.db.DatabaseKind;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.db.SystemScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보낼 메시지 테이블 ({@code notifications}) 접근.
 * Access to {@code notifications}: the outbox of Telegram messages and the in-app notifications.
 *
 * <p>Queue methods ({@link #queueTelegram}, {@link #addInApp}) join the caller's transaction, which must have
 * system scope (a job, the webhook processing): row-level security lets only system sessions write messages.
 * Sender methods run in their own short system transaction. A claim moves {@code send_after} forward by the
 * lease, so a sender that dies mid-send leaves the message to be tried again (at least once, never lost).
 */
// req: ADR-007 #1/#6, ADR-010, DB §4.12
@Component
public class NotificationRepository {

    /**
     * 큐에 넣을 텔레그램 메시지.
     * A Telegram message to queue.
     *
     * @param userId      recipient user, or {@code null} for a reply to a chat without a user
     * @param chatId      chat for a reply to an unlinked chat, else {@code null} (the user's chat is read when sending)
     * @param bot         sending bot
     * @param kind        kind (gives the priority)
     * @param message     text in the recipient's language
     * @param relatedType e.g. {@code ATTENDANCE}, or {@code null}
     * @param relatedId   e.g. the attendance session, or {@code null}
     * @param dedupeKey   one message per key (a second queue with the same key does nothing), or {@code null}
     * @param sendAfter   earliest send time
     */
    public record NewMessage(Long userId, Long chatId, int bot, MessageKind kind, String message, String relatedType,
            Long relatedId, String dedupeKey, Instant sendAfter) {
    }

    /**
     * 보낼 차례가 된 메시지.
     * A message claimed for sending.
     *
     * @param id       message ID
     * @param userId   recipient user or {@code null}
     * @param chatId   chat to send to, or {@code null} when the user is no longer linked
     * @param kind     kind
     * @param message  text
     * @param attempts tries including this one
     */
    public record Claimed(long id, Long userId, Long chatId, MessageKind kind, String message, int attempts) {
    }

    private final JdbcClient jdbc;
    private final DatabaseKind db;
    private final TransactionTemplate tx;
    private final TransactionTemplate newTx;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the repository.
     *
     * @param jdbc      JDBC client
     * @param db        database kind
     * @param txManager transaction manager
     * @param clock     clock (tests move time)
     */
    public NotificationRepository(JdbcClient jdbc, DatabaseKind db, PlatformTransactionManager txManager, Clock clock) {
        this.jdbc = jdbc;
        this.db = db;
        this.tx = new TransactionTemplate(txManager);
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    private Timestamp now() {
        return DbTime.timestamp(clock);
    }

    /**
     * 텔레그램 메시지를 큐에 넣는다 (호출자의 시스템 트랜잭션 안).
     * Queues a Telegram message inside the caller's (system) transaction.
     *
     * @param m the message
     * @return {@code true} when queued, {@code false} when a message with the same dedupe key exists
     */
    // req: ADR-007 #1, ADR-010 (dedupe)
    public boolean queueTelegram(NewMessage m) {
        Timestamp now = now();
        Timestamp after = m.sendAfter() == null ? now : Timestamp.from(m.sendAfter());
        return jdbc.sql("""
                insert into notifications (user_id, chat_id, channel, bot, priority, kind, message, related_type,
                                           related_id, dedupe_key, send_after, created_at)
                values (?, ?, 'TELEGRAM', ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing""")
                .params(m.userId(), m.chatId(), m.bot(), m.kind().priority(), m.kind().name(), m.message(),
                        m.relatedType(), m.relatedId(), m.dedupeKey(), after, now)
                .update() > 0;
    }

    /**
     * 앱 안 알림을 추가한다 (호출자의 시스템 트랜잭션 안).
     * Adds an in-app notification inside the caller's (system) transaction.
     *
     * @param userId      recipient
     * @param kind        kind
     * @param message     text in the recipient's language
     * @param relatedType related record type or {@code null}
     * @param relatedId   related record or {@code null}
     * @param dedupeKey   one notification per key, or {@code null}
     * @return {@code true} when added
     */
    // req: FR-COM-002
    public boolean addInApp(long userId, MessageKind kind, String message, String relatedType, Long relatedId,
            String dedupeKey) {
        Timestamp now = now();
        return jdbc.sql("""
                insert into notifications (user_id, channel, priority, kind, message, status, related_type, related_id,
                                           dedupe_key, send_after, created_at, sent_at)
                values (?, 'IN_APP', ?, ?, ?, 'SENT', ?, ?, ?, ?, ?, ?) on conflict do nothing""")
                .params(userId, kind.priority(), kind.name(), message, relatedType, relatedId, dedupeKey, now, now, now)
                .update() > 0;
    }

    /**
     * 보낼 차례인 메시지를 우선순위 순으로 가져간다.
     * Claims up to {@code limit} due Telegram messages of one bot, most urgent first.
     *
     * @param bot   bot number
     * @param limit most messages to claim
     * @param lease how long the claim holds before another sender may retry the message
     * @return the claimed messages (may be empty)
     */
    // req: ADR-007 #6 (priority), ADR-010 (SKIP LOCKED, lease)
    public List<Claimed> claim(int bot, int limit, java.time.Duration lease) {
        if (limit <= 0) {
            return List.of();
        }
        return inSystemTx(() -> {
            Timestamp now = now();
            Timestamp until = Timestamp.from(now.toInstant().plus(lease));
            List<Long> ids = jdbc.sql("select id from notifications where status = 'PENDING' and channel = 'TELEGRAM' "
                    + "and bot = ? and send_after <= ? order by priority, send_after, id limit ? for update"
                    + (db.postgres() ? " skip locked" : ""))
                    .params(bot, now, limit).query(Long.class).list();
            List<Claimed> claimed = new ArrayList<>();
            for (Long id : ids) {
                int taken = jdbc.sql("""
                        update notifications set attempts = attempts + 1, send_after = ?
                        where id = ? and status = 'PENDING' and send_after <= ?""").params(until, id, now).update();
                if (taken == 0) {
                    continue;
                }
                claimed.add(jdbc.sql("""
                        select n.id, n.user_id,
                               case when n.user_id is null then n.chat_id
                                    when u.telegram_bot = n.bot and u.is_active then u.telegram_chat_id end,
                               n.kind, n.message, n.attempts
                        from notifications n left join users u on u.id = n.user_id
                        where n.id = ?""").param(id)
                        .query((rs, row) -> new Claimed(rs.getLong(1), nullableLong(rs.getObject(2)),
                                nullableLong(rs.getObject(3)), MessageKind.valueOf(rs.getString(4)), rs.getString(5),
                                rs.getInt(6)))
                        .single());
            }
            return claimed;
        });
    }

    /**
     * 보냄으로 표시한다. 비밀 문구는 지운다.
     * Marks a message SENT; a secret text (a code) is cleared.
     *
     * @param id message ID
     */
    public void markSent(long id) {
        inSystemTx(() -> jdbc.sql("""
                update notifications set status = 'SENT', sent_at = ?, last_error = null,
                       message = case when kind = 'PASSWORD_RESET_CODE' then null else message end
                where id = ? and status = 'PENDING'""").params(now(), id).update());
    }

    /**
     * 나중에 다시 보낸다.
     * Schedules another try.
     *
     * @param id          message ID
     * @param at          when
     * @param reason      short reason (no personal data), or {@code null}
     * @param countAttempt {@code false} when the try did not reach Telegram (rate limit wait): the attempt is given back
     */
    public void retryAt(long id, Instant at, String reason, boolean countAttempt) {
        inSystemTx(() -> jdbc.sql("update notifications set send_after = ?, last_error = coalesce(?, last_error)"
                + (countAttempt ? "" : ", attempts = attempts - 1") + " where id = ? and status = 'PENDING'")
                .params(Timestamp.from(at), reason, id).update());
    }

    /**
     * 실패(FAILED) 또는 취소(CANCELLED)로 끝낸다. 비밀 문구는 지운다.
     * Ends a message as FAILED or CANCELLED; a secret text is cleared.
     *
     * @param id     message ID
     * @param status {@code FAILED} or {@code CANCELLED}
     * @param reason short reason
     */
    public void finish(long id, String status, String reason) {
        if (!"FAILED".equals(status) && !"CANCELLED".equals(status)) {
            throw new IllegalArgumentException(status);
        }
        inSystemTx(() -> jdbc.sql("""
                update notifications set status = ?, last_error = ?,
                       message = case when kind = 'PASSWORD_RESET_CODE' then null else message end
                where id = ? and status = 'PENDING'""").params(status, truncate(reason), id).update());
    }

    /**
     * 사용자가 봇을 막음: 연결을 끊고 기다리는 메시지를 취소한다.
     * The user blocked the bot (or the chat is gone): unlinks that chat and cancels the user's waiting messages.
     *
     * @param userId user
     * @param chatId the chat that refused (only unlinked if it is still the user's chat)
     * @return {@code true} when the user was unlinked now
     */
    // req: ADR-010 (403 → unlink)
    public boolean unlinkBlocked(long userId, long chatId) {
        return inSystemTx(() -> {
            int unlinked = jdbc.sql("update users set telegram_chat_id = null, telegram_linked_at = null "
                    + "where id = ? and telegram_chat_id = ?").params(userId, chatId).update();
            cancelPending(userId, "chat blocked");
            return unlinked > 0;
        });
    }

    /**
     * 사용자의 기다리는 텔레그램 메시지를 취소한다 (호출자 트랜잭션 또는 새 트랜잭션).
     * Cancels a user's waiting Telegram messages (e.g. after unlinking).
     *
     * @param userId user
     * @param reason short reason
     * @return messages cancelled
     */
    public int cancelPending(long userId, String reason) {
        return jdbc.sql("update notifications set status = 'CANCELLED', last_error = ?, "
                + "message = case when kind = 'PASSWORD_RESET_CODE' then null else message end "
                + "where user_id = ? and status = 'PENDING'").params(truncate(reason), userId).update();
    }

    /**
     * 삭제·철회된 대상의 기다리는 텔레그램 메시지를 커밋 후 취소한다.
     * Cancels the waiting Telegram messages about something that was removed or withdrawn (an announcement, a
     * result publication): without this a large fan-out keeps sending for hours (S6-T13 code review M2). Runs after
     * the caller's transaction commits (nothing is cancelled when the removal rolls back), in its own system
     * transaction (only system sessions may write notifications, RLS). Uses {@code ix_notifications_related_pending}.
     *
     * @param relatedType e.g. {@code announcements}, {@code result_publications}
     * @param ids         the removed or withdrawn rows
     * @param reason      short reason
     */
    // req: S6-T13 review M2, ADR-010
    public void cancelRelatedAfterCommit(String relatedType, List<Long> ids, String reason) {
        if (ids.isEmpty()) {
            return;
        }
        Runnable cancel = () -> SystemScope.run(() -> newTx.execute(s -> jdbc.sql("""
                        update notifications set status = 'CANCELLED', last_error = :reason
                        where related_type = :type and related_id in (:ids) and status = 'PENDING'""")
                .param("reason", truncate(reason)).param("type", relatedType).param("ids", ids).update()));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cancel.run();
                }
            });
        } else {
            cancel.run();
        }
    }

    private <T> T inSystemTx(Supplier<T> work) {
        return SystemScope.run(() -> tx.execute(status -> work.get()));
    }

    private static Long nullableLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static String truncate(String text) {
        return text == null || text.length() <= 200 ? text : text.substring(0, 200);
    }
}
