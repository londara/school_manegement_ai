package kh.sms.auth.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.auth.infrastructure.SessionRepository;
import kh.sms.auth.security.PermissionVersions;
import kh.sms.jobs.JobQueue;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.db.SystemScope;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 텔레그램 코드로 비밀번호 재설정 (SMS 없음).
 * Password reset with a 6-digit code sent by Telegram (FR-AUTH-006, BR-058: no SMS).
 *
 * <p>The request never says whether the account exists: the web request only queues a job, the same way for every
 * username, and always answers {@code 202}. The job ({@code PASSWORD_RESET_CODE}) makes the code only for an
 * active account with Telegram linked and queues it to that chat (priority 0). Only the SHA-256 hash of the code
 * is stored; it is valid 10 minutes, used once, allows 5 wrong tries, and a new code replaces the older one.
 * A successful reset ends every session of the user and unlocks the account. Users without Telegram ask their
 * school admin for a temporary password (FR-AUTH-007).
 */
// req: FR-AUTH-006, BR-058, API-AUTH-06, API-AUTH-07, NFR-SEC-CHANNEL
@Service
public class PasswordResetService {

    /** Job type that makes and sends the code. */
    public static final String JOB_TYPE = "PASSWORD_RESET_CODE";
    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final int MAX_TRIES = 5;
    /** Codes sent to one account per hour (a stranger cannot flood a parent's Telegram). */
    static final int CODES_PER_HOUR = 3;
    /** Codes per account and day (security review F3): at most 6 × 5 = 30 guesses a day at one account. */
    static final int CODES_PER_DAY = 6;

    /**
     * 작업 입력.
     * Job input: the username as typed.
     *
     * @param username username
     */
    public record CodeRequest(String username) {
    }

    /**
     * 보낼 코드 (작업이 텔레그램 큐에 넣는다).
     * A code to send; the job queues it to the user's chat.
     *
     * @param codeId   verification code row
     * @param userId   user
     * @param chatId   linked chat
     * @param bot      bot number
     * @param code     6 digits (never stored)
     * @param language user's language ({@code km} / {@code en})
     */
    public record IssuedCode(long codeId, long userId, long chatId, int bot, String code, String language) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final SessionRepository sessions;
    private final PermissionVersions versions;
    private final PasswordEncoder passwords;
    private final AuditService audit;
    private final SecurityProperties props;
    private final TransactionTemplate tx;
    private final JobQueue jobs;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc      JDBC client
     * @param accounts  accounts
     * @param sessions  sessions
     * @param versions  permission versions (old access tokens stop working)
     * @param passwords password encoder
     * @param audit     audit log
     * @param props     security settings (password rules)
     * @param tx        short transactions (hashing stays outside them)
     * @param jobs      job queue (the code is made and sent in a job)
     * @param clock     clock
     */
    public PasswordResetService(JdbcClient jdbc, AccountRepository accounts, SessionRepository sessions,
            PermissionVersions versions, PasswordEncoder passwords, AuditService audit, SecurityProperties props,
            TransactionTemplate tx, JobQueue jobs, Clock clock) {
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.sessions = sessions;
        this.versions = versions;
        this.passwords = passwords;
        this.audit = audit;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * 재설정 요청 (API-AUTH-06): 어떤 사용자명이든 같은 방식으로 작업만 큐에 넣는다.
     * Queues the code job for a username. Every username takes the same path (one insert), so the answer and its
     * timing do not reveal whether the account exists.
     *
     * @param username username as typed
     */
    // req: FR-AUTH-006, API-AUTH-06, API Appendix A (no account enumeration)
    public void request(String username) {
        SystemScope.run(() -> tx.execute(s -> jobs.enqueueAt(JOB_TYPE, null, new CodeRequest(username.strip()), null)));
    }

    /**
     * 코드를 만든다 (작업 안, 시스템 범위). 활성 계정 + 텔레그램 연결일 때만.
     * Makes a reset code for a username, inside the job's system transaction. Returns nothing (silently) when the
     * account is unknown, disabled, has no Telegram, or already got {@value #CODES_PER_HOUR} codes this hour.
     *
     * @param username username as typed
     * @return the code to send, or {@code null}
     */
    // req: FR-AUTH-006, API-AUTH-06
    @Transactional(propagation = Propagation.MANDATORY)
    public IssuedCode issue(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        record Target(long id, Long chat, int bot, String language) {
        }
        Target t = jdbc.sql("""
                        select id, telegram_chat_id, telegram_bot, preferred_language from users
                        where lower(username) = lower(?) and is_active""")
                .param(username.strip())
                .query((rs, n) -> new Target(rs.getLong(1), (Long) rs.getObject(2, Long.class), rs.getInt(3),
                        rs.getString(4)))
                .optional().orElse(null);
        if (t == null || t.chat() == null) {
            return null;
        }
        Timestamp now = DbTime.timestamp(clock);
        // the user row lock serialises two requests for the same account, so the hourly count below is exact
        jdbc.sql("select id from users where id = ? for update").param(t.id()).query(Long.class).single();
        // per hour and per day (security review F3); one indexed count of today's codes of this user
        Instant hourAgo = now.toInstant().minus(Duration.ofHours(1));
        long[] recent = jdbc.sql("select count(*), count(case when created_at > ? then 1 end) from verification_codes "
                + "where user_id = ? and purpose = 'PASSWORD_RESET' and created_at > ?")
                .params(Timestamp.from(hourAgo), t.id(), Timestamp.from(now.toInstant().minus(Duration.ofDays(1))))
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
        if (recent[1] >= CODES_PER_HOUR || recent[0] >= CODES_PER_DAY) {
            return null;
        }
        // one valid code per user: the older one stops working
        jdbc.sql("update verification_codes set used_at = ? where user_id = ? and purpose = 'PASSWORD_RESET' "
                + "and used_at is null").params(now, t.id()).update();
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        Instant expires = now.toInstant().plus(CODE_TTL);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("insert into verification_codes (user_id, purpose, code_hash, sent_to, expires_at, created_at) "
                + "values (?, 'PASSWORD_RESET', ?, ?, ?, ?)")
                .params(t.id(), sha256(code), Long.toString(t.chat()), Timestamp.from(expires), now)
                .update(keys, "id");
        long codeId = keys.getKeyAs(Number.class).longValue();
        audit.record(AuditEntry.of("PASSWORD_RESET_CODE", "users", t.id(), null, null, Map.of("channel", "TELEGRAM")));
        return new IssuedCode(codeId, t.id(), t.chat(), t.bot(), code, t.language());
    }

    /**
     * 코드 + 새 비밀번호로 재설정 (API-AUTH-07).
     * Resets the password with the code and a new password; every session of the user ends.
     *
     * @param username    username
     * @param code        6 digits
     * @param newPassword new password
     * @throws ApiException {@code INVALID_CODE} (unknown user, wrong, used or expired code),
     *                      {@code WEAK_PASSWORD}; a used-up code is also {@code INVALID_CODE} (review F2)
     */
    // req: FR-AUTH-006, API-AUTH-07, TM-001
    public void confirm(String username, String code, String newPassword) {
        int min = props.password().minLength();
        if (newPassword.length() < min) {
            throw new ApiException(ErrorCode.WEAK_PASSWORD, Map.of("min", min));
        }
        // the check commits on its own, so a wrong try is counted even though the request then fails
        Checked found = SystemScope.run(() -> tx.execute(s -> check(username, code)));
        if (found.error() != null) {
            throw new ApiException(found.error());
        }
        long userId = found.userId();
        long codeId = found.codeId();
        // Argon2id runs outside any transaction (no connection held while hashing)
        String hash = passwords.encode(newPassword);
        SystemScope.run(() -> tx.execute(s -> {
            Timestamp now = DbTime.timestamp(clock);
            // used once: the conditional write is the check (two confirms at once → one wins)
            if (jdbc.sql("update verification_codes set used_at = ? where id = ? and used_at is null")
                    .params(now, codeId).update() == 0) {
                throw new ApiException(ErrorCode.INVALID_CODE);
            }
            accounts.updatePassword(userId, hash, false);
            sessions.revokeAllForUser(userId, "PASSWORD_RESET", null);
            versions.bump(Set.of(userId));
            audit.record(AuditEntry.of("PASSWORD_RESET", "users", userId, null, null,
                    Map.of("passwordChanged", true, "channel", "TELEGRAM")));
            return null;
        }));
    }

    private record Checked(long userId, long codeId, ErrorCode error) {
        static Checked fail(ErrorCode error) {
            return new Checked(0, 0, error);
        }
    }

    /** Checks the code; a wrong code costs one try (conditional write, so parallel guesses all count). */
    private Checked check(String username, String code) {
        Timestamp now = DbTime.timestamp(clock);
        record Active(long id, long userId, String hash, int attempts) {
        }
        Active a = jdbc.sql("""
                        select c.id, c.user_id, c.code_hash, c.attempts from verification_codes c
                        join users u on u.id = c.user_id
                        where lower(u.username) = lower(?) and u.is_active and c.purpose = 'PASSWORD_RESET'
                          and c.used_at is null and c.expires_at > ?
                        order by c.id desc limit 1""")
                .params(username.strip(), now)
                .query((rs, n) -> new Active(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4)))
                .optional().orElse(null);
        if (a == null) {
            return Checked.fail(ErrorCode.INVALID_CODE);
        }
        if (a.attempts() >= MAX_TRIES) {
            return Checked.fail(ErrorCode.INVALID_CODE);   // used up: the same answer as a wrong code (review F2)
        }
        boolean match = MessageDigest.isEqual(a.hash().getBytes(StandardCharsets.US_ASCII),
                sha256(code.strip()).getBytes(StandardCharsets.US_ASCII));
        if (!match) {
            // conditional write: parallel wrong guesses each cost a try and never go past the limit
            jdbc.sql("update verification_codes set attempts = attempts + 1 where id = ? "
                    + "and attempts < ?").params(a.id(), MAX_TRIES).update();
            // the same answer as for an unknown user (security review F2): no hint which accounts exist
            return Checked.fail(ErrorCode.INVALID_CODE);
        }
        return new Checked(a.userId(), a.id(), null);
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
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 사용자 언어 (기본 크메르어).
     * The user's language; Khmer unless they chose English.
     *
     * @param language {@code km} or {@code en}
     * @return the locale
     */
    public static Locale locale(String language) {
        return "en".equals(language) ? Locale.ENGLISH : KhmerDigits.KHMER;
    }
}
