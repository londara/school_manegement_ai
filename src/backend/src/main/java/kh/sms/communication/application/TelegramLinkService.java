package kh.sms.communication.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.communication.telegram.TelegramProperties;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.RateLimiter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 텔레그램 연결: 6자리 코드 발급, 봇에서 연결, 연결 해제.
 * Links a user's Telegram chat to their account with a 6-digit code (FR-PAR-001, ADR-006 #9, ADR-010 #2).
 *
 * <p>A code is made by the user (profile, API-COM-06) or by the school for a parent login. Only its SHA-256 hash
 * is stored; it is valid 10 minutes, used once, and a new code replaces the user's older one. The bot does not
 * know the user, so it finds the code by its hash among the unused codes; wrong tries are limited per chat
 * (5 in 15 minutes). One chat per user and one user per chat ({@code users.telegram_chat_id} is unique).
 */
// req: FR-PAR-001, API-COM-06, API-COM-07, ADR-006 #9, ADR-010 #2, TM-003
@Service
public class TelegramLinkService {

    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final int CHAT_TRIES = 5;
    static final Duration CHAT_TRIES_WINDOW = Duration.ofMinutes(15);
    static final int CODES_PER_HOUR = 10;

    /**
     * 발급한 연결 코드.
     * A new link code; shown once.
     *
     * @param code        6 digits
     * @param expiresAt   end of validity
     * @param botUsername the bot to send it to
     * @param link        {@code https://t.me/<bot>?start=<code>} (opens the bot with the code filled in)
     */
    public record LinkCode(String code, Instant expiresAt, String botUsername, String link) {
    }

    /**
     * 내 텔레그램 연결 상태.
     * My Telegram link state.
     *
     * @param linked      linked or not
     * @param linkedAt    when, if linked
     * @param botUsername the bot (for the "open the bot" button)
     */
    public record LinkStatus(boolean linked, Instant linkedAt, String botUsername) {
    }

    /**
     * 봇에서 코드를 보냈을 때의 결과.
     * What happened when a chat sent a code to the bot.
     *
     * @param outcome     {@code LINKED}, {@code ALREADY_LINKED} (to this user), or an error code
     *                    ({@code INVALID_CODE}, {@code CODE_ATTEMPTS_EXCEEDED}, {@code TELEGRAM_ALREADY_LINKED})
     * @param userId      the linked user, if any
     * @param displayName the linked user's name, if any
     * @param language    the user's language, or {@code null} when no user was found
     */
    public record LinkResult(String outcome, Long userId, String displayName, String language) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final RateLimiter limiter;
    private final TelegramProperties telegram;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc     JDBC client
     * @param audit    audit log
     * @param limiter  rate limits (codes per user, tries per chat)
     * @param telegram bot settings
     * @param clock    clock
     */
    public TelegramLinkService(JdbcClient jdbc, AuditService audit, RateLimiter limiter, TelegramProperties telegram,
            Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.limiter = limiter;
        this.telegram = telegram;
        this.clock = clock;
    }

    /**
     * 내 계정용 연결 코드 (API-COM-06).
     * Makes a link code for the current user.
     *
     * @return the code (shown once)
     */
    // req: API-COM-06, FR-PAR-001
    @Transactional
    public LinkCode codeForMe() {
        long userId = CurrentUsers.require().userId();
        limiter.enforce("tg:code:" + userId, CODES_PER_HOUR, Duration.ofHours(1));
        return issue(userId);
    }

    /**
     * 사용자에게 새 연결 코드를 발급한다 (권한 확인은 호출자). 이전 코드는 무효.
     * Issues a new link code for a user, replacing their older unused one. The caller checks the permission
     * (the user themself, or school staff for a parent login) and runs in a transaction.
     *
     * @param userId the user to link
     * @return the code (shown once)
     */
    // req: FR-PAR-001 (code from the school, PM 2026-12-09)
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public LinkCode issue(long userId) {
        Timestamp now = DbTime.timestamp(clock);
        // one valid code per user: the older one stops working (conditional write, no read first)
        jdbc.sql("update verification_codes set used_at = ? where user_id = ? and purpose = 'TELEGRAM_LINK' "
                + "and used_at is null").params(now, userId).update();
        Instant expires = now.toInstant().plus(CODE_TTL);
        for (int attempt = 0; attempt < 5; attempt++) {
            String code = String.format("%06d", RANDOM.nextInt(1_000_000));
            String hash = sha256(code);
            // a code must point to one user only: skip a value another user holds right now (≈ never at pilot size)
            boolean taken = jdbc.sql("select count(*) from verification_codes where code_hash = ? "
                    + "and purpose = 'TELEGRAM_LINK' and used_at is null and expires_at > ?")
                    .params(hash, now).query(Long.class).single() > 0;
            if (taken) {
                continue;
            }
            jdbc.sql("insert into verification_codes (user_id, purpose, code_hash, expires_at, created_at) "
                    + "values (?, 'TELEGRAM_LINK', ?, ?, ?)").params(userId, hash, Timestamp.from(expires), now).update();
            String bot = botUsername();
            return new LinkCode(code, expires, bot, bot == null ? null : "https://t.me/" + bot + "?start=" + code);
        }
        throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE);
    }

    /**
     * 내 연결 상태.
     * The current user's link state.
     *
     * @return the state
     */
    // req: FR-PAR-001, FR-COM-002
    @Transactional(readOnly = true)
    public LinkStatus status() {
        long userId = CurrentUsers.require().userId();
        return jdbc.sql("select telegram_chat_id, telegram_linked_at from users where id = ?").param(userId)
                .query((rs, n) -> {
                    Timestamp at = rs.getTimestamp(2);
                    return new LinkStatus(rs.getObject(1) != null, at == null ? null : at.toInstant(), botUsername());
                }).single();
    }

    /**
     * 내 텔레그램 연결을 끊는다 (API-COM-07).
     * Unlinks the current user's Telegram. Waiting messages are dropped by the sender (no chat any more).
     */
    // req: API-COM-07
    @Transactional
    public void unlinkMe() {
        long userId = CurrentUsers.require().userId();
        int rows = jdbc.sql("update users set telegram_chat_id = null, telegram_linked_at = null, "
                + "updated_at = current_timestamp where id = ? and telegram_chat_id is not null").param(userId).update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.TELEGRAM_NOT_LINKED);
        }
        audit.record(AuditEntry.of("UPDATE", "users", userId, null, Map.of("telegram", "LINKED"),
                Map.of("telegram", "UNLINKED")));
    }

    /**
     * 봇이 받은 코드로 대화를 연결한다 (시스템 범위, 호출자 트랜잭션 안).
     * Links a chat with the code it sent to the bot. Runs in the webhook job (system scope, caller's transaction).
     *
     * @param bot    bot number
     * @param chatId the chat that sent the code
     * @param code   6 digits (already normalised)
     * @return what happened (the caller replies)
     */
    // req: FR-PAR-001, ADR-006 #9, TM-003, UC-006 E-1 / E-2
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public LinkResult linkChat(int bot, long chatId, String code) {
        // wrong guesses are limited per chat: the bot cannot tell whose code a wrong guess was meant to be
        if (limiter.check("tg:link:" + bot + ":" + chatId, CHAT_TRIES, CHAT_TRIES_WINDOW).isPresent()) {
            return new LinkResult(ErrorCode.CODE_ATTEMPTS_EXCEEDED.name(), null, null, null);
        }
        Timestamp now = DbTime.timestamp(clock);
        List<long[]> codes = jdbc.sql("select id, user_id from verification_codes where code_hash = ? "
                + "and purpose = 'TELEGRAM_LINK' and used_at is null and expires_at > ?")
                .params(sha256(code), now).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).list();
        if (codes.size() != 1) {
            return new LinkResult(ErrorCode.INVALID_CODE.name(), null, null, null);
        }
        long codeId = codes.get(0)[0];
        long userId = codes.get(0)[1];
        Object[] user = jdbc.sql("select display_name, preferred_language, is_active from users where id = ?")
                .param(userId).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBoolean(3)})
                .single();
        if (!(Boolean) user[2]) {
            return new LinkResult(ErrorCode.INVALID_CODE.name(), null, null, null);
        }
        Long holder = jdbc.sql("select id from users where telegram_chat_id = ?").param(chatId).query(Long.class)
                .optional().orElse(null);
        if (holder != null && holder != userId) {
            return new LinkResult(ErrorCode.TELEGRAM_ALREADY_LINKED.name(), null, null, (String) user[1]);
        }
        // the code is used once: the conditional write is the check (two chats sending it at once → one wins)
        if (jdbc.sql("update verification_codes set used_at = ?, sent_to = ? where id = ? and used_at is null")
                .params(now, Long.toString(chatId), codeId).update() == 0) {
            return new LinkResult(ErrorCode.INVALID_CODE.name(), null, null, null);
        }
        if (holder != null) {
            return new LinkResult("ALREADY_LINKED", userId, (String) user[0], (String) user[1]);
        }
        jdbc.sql("update users set telegram_chat_id = ?, telegram_linked_at = ?, telegram_bot = ?, "
                + "updated_at = current_timestamp where id = ?").params(chatId, now, bot, userId).update();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("telegram", "LINKED");
        after.put("bot", bot);
        audit.record(AuditEntry.of("UPDATE", "users", userId, null, null, after));
        return new LinkResult("LINKED", userId, (String) user[0], (String) user[1]);
    }

    private String botUsername() {
        return telegram.bot(1).map(TelegramProperties.Bot::username).orElse(null);
    }

    /**
     * 코드의 SHA-256 (16진수).
     * SHA-256 of a code, hex.
     *
     * @param code code
     * @return 64 hex characters
     */
    static String sha256(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
