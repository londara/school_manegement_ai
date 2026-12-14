package kh.sms.auth.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.auth.infrastructure.AccountRepository.LoginRow;
import kh.sms.auth.infrastructure.LoginHistoryRepository;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비밀번호 로그인 검사 (잠금·이력 포함).
 * Checks a password login, including lockout and login history (FR-AUTH-001/002).
 *
 * <p>Returns an outcome instead of throwing, so the failure counter and history are committed even when the
 * login fails. Unknown usernames and wrong passwords give the same answer, take the same hashing time and are
 * counted the same way, so the response never reveals whether an account exists (API Appendix A.1).
 *
 * <p>The password hash (Argon2id, deliberately slow) is checked <b>outside</b> any transaction: the account is
 * read in one short transaction and the result written in another, so a burst of logins (every teacher at
 * 7:00) never holds database connections while hashing and cannot starve attendance requests (S3-T11).
 */
// req: FR-AUTH-001, FR-AUTH-002, BR-055, BR-057, TC-001-01..03, NFR-PERF-02, NFR-SCALE-02
@Service
public class LoginService {

    /**
     * 로그인 결과.
     * Result of a login check.
     *
     * @param userId user ID when successful
     * @param error  error code when failed
     * @param args   placeholder values of the error
     */
    public record Outcome(Long userId, ErrorCode error, Map<String, Object> args) {
        static Outcome ok(long userId) {
            return new Outcome(userId, null, Map.of());
        }

        static Outcome fail(ErrorCode code) {
            return new Outcome(null, code, Map.of());
        }

        static Outcome locked(Duration remaining) {
            long minutes = Math.max(1, (remaining.toSeconds() + 59) / 60);
            return new Outcome(null, ErrorCode.ACCOUNT_LOCKED, Map.of("minutes", minutes));
        }

        /**
         * 성공 여부.
         * Tells whether the login succeeded.
         *
         * @return {@code true} on success
         */
        public boolean success() {
            return error == null;
        }
    }

    private final AccountRepository accounts;
    private final LoginHistoryRepository history;
    private final PasswordEncoder passwords;
    private final FastStore store;
    private final SecurityProperties props;
    private final TransactionTemplate tx;
    private final String dummyHash;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param accounts  accounts
     * @param history   login history
     * @param passwords password encoder
     * @param store     key-value store (unknown-username counters)
     * @param props     security settings
     * @param tx        short transactions around the reads and writes (never around hashing)
     */
    public LoginService(AccountRepository accounts, LoginHistoryRepository history, PasswordEncoder passwords,
            FastStore store, SecurityProperties props, TransactionTemplate tx) {
        this.accounts = accounts;
        this.history = history;
        this.passwords = passwords;
        this.store = store;
        this.props = props;
        this.tx = tx;
        this.dummyHash = passwords.encode("timing-equalizer-not-a-password");
    }

    /**
     * 로그인 검사.
     * Checks a login.
     *
     * @param username  username as typed
     * @param password  password
     * @param ip        client IP
     * @param userAgent user agent
     * @return the outcome
     */
    // req: FR-AUTH-001, FR-AUTH-002
    public Outcome login(String username, String password, String ip, String userAgent) {
        int maxFailures = props.lockout().maxFailures();
        Duration lockFor = props.lockout().duration();
        LoginRow row = tx.execute(status -> accounts.findLogin(username).orElse(null));

        if (row == null) {
            passwords.matches(password, dummyHash);
            String key = "login:unknown:" + username.toLowerCase(java.util.Locale.ROOT);
            long attempts = store.increment(key, lockFor);
            tx.executeWithoutResult(status -> history.record(null, username, false, "UNKNOWN_USER", ip, userAgent));
            return attempts > maxFailures ? Outcome.locked(store.timeToLive(key))
                    : Outcome.fail(ErrorCode.INVALID_CREDENTIALS);
        }

        Instant now = Instant.now();
        if (row.lockedUntil() != null && row.lockedUntil().isAfter(now)) {
            tx.executeWithoutResult(status -> history.record(row.id(), username, false, "LOCKED", ip, userAgent));
            return Outcome.locked(Duration.between(now, row.lockedUntil()));
        }

        // N3-01: count the attempt atomically before checking the password. The lock above is read first and written
        // only after a wrong password, so parallel guesses from many addresses would all be checked. This counter
        // lets at most maxFailures guesses per account through in one lock period, however many arrive together.
        String attemptsKey = AccountRepository.attemptsKey(row.id());
        if (store.increment(attemptsKey, lockFor) > maxFailures) {
            tx.executeWithoutResult(status -> history.record(row.id(), username, false, "LOCKED", ip, userAgent));
            return Outcome.locked(store.timeToLive(attemptsKey));
        }

        if (!passwords.matches(password, row.passwordHash())) {
            tx.executeWithoutResult(status -> {
                accounts.recordFailure(row.id(), maxFailures, now.plus(lockFor));
                history.record(row.id(), username, false, "WRONG_PASSWORD", ip, userAgent);
            });
            return Outcome.fail(ErrorCode.INVALID_CREDENTIALS);
        }

        if (!row.active()) {
            tx.executeWithoutResult(status -> history.record(row.id(), username, false, "DISABLED", ip, userAgent));
            return Outcome.fail(ErrorCode.ACCOUNT_DISABLED);
        }

        // RA-5-06: a temporary password works for a limited time; told only after the right password, so a guesser
        // learns nothing. The school or administrator issues a new one.
        if (row.temporaryPasswordExpiresAt() != null && !row.temporaryPasswordExpiresAt().isAfter(now)) {
            tx.executeWithoutResult(status -> history.record(row.id(), username, false, "TEMP_PASSWORD_EXPIRED", ip,
                    userAgent));
            return Outcome.fail(ErrorCode.TEMP_PASSWORD_EXPIRED);
        }

        boolean unlocked = Boolean.TRUE.equals(tx.execute(status -> {
            if (!accounts.recordSuccess(row.id(), now)) {
                history.record(row.id(), username, false, "LOCKED", ip, userAgent);
                return false;
            }
            history.record(row.id(), username, true, null, ip, userAgent);
            return true;
        }));
        if (unlocked) {
            store.delete(attemptsKey);
        }
        return unlocked ? Outcome.ok(row.id()) : Outcome.locked(lockFor);
    }
}
