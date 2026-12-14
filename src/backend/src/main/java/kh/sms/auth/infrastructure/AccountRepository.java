package kh.sms.auth.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import kh.sms.auth.domain.Account;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.RoleGrant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 사용자 계정 저장소 (SQL).
 * User account repository (plain SQL).
 */
// req: FR-AUTH-001..009, FR-ADM-002, DB design §4.4
@Repository
public class AccountRepository {

    /**
     * 로그인 검사에 필요한 값.
     * Values needed to check a login.
     *
     * @param id            user ID
     * @param passwordHash  Argon2id hash
     * @param active        account enabled
     * @param failedLogins  wrong passwords in a row
     * @param lockedUntil   lock end, may be {@code null}
     * @param temporaryPasswordExpiresAt when the temporary password stops working, or {@code null} (RA-5-06)
     */
    public record LoginRow(long id, String passwordHash, boolean active, int failedLogins, Instant lockedUntil,
            Instant temporaryPasswordExpiresAt) {
    }

    private final JdbcClient jdbc;
    private final FastStore store;

    /**
     * 생성자.
     * Creates the repository.
     *
     * @param jdbc  JDBC client
     * @param store fast store holding the login attempt counter
     */
    public AccountRepository(JdbcClient jdbc, FastStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    /**
     * 로그인 시도 카운터 키.
     * Key of the per-account login attempt counter. Counted before the password check, so parallel guesses can
     * not slip past the lock (re-review N3-01). Cleared wherever the lock is cleared.
     *
     * @param userId user ID
     * @return the key
     */
    // req: FR-AUTH-002, NFR-SEC-RATE, re-review N3-01
    public static String attemptsKey(long userId) {
        return "login:attempts:" + userId;
    }

    /**
     * 사용자 이름으로 로그인 값 조회.
     * Finds the login values by username.
     *
     * @param username username (case-insensitive)
     * @return the row, if the user exists
     */
    public Optional<LoginRow> findLogin(String username) {
        return jdbc.sql("""
                        select id, password_hash, is_active, failed_login_count, locked_until,
                               temporary_password_expires_at
                        from users where lower(username) = lower(?)""")
                .param(username)
                .query((rs, n) -> new LoginRow(rs.getLong("id"), rs.getString("password_hash"),
                        rs.getBoolean("is_active"), rs.getInt("failed_login_count"),
                        toInstant(rs.getTimestamp("locked_until")),
                        toInstant(rs.getTimestamp("temporary_password_expires_at"))))
                .optional();
    }

    /**
     * 비밀번호 해시 조회.
     * Reads the password hash.
     *
     * @param userId user ID
     * @return the hash
     */
    public Optional<String> passwordHash(long userId) {
        return jdbc.sql("select password_hash from users where id = ?").param(userId).query(String.class).optional();
    }

    /**
     * 계정 + 역할 조회.
     * Loads an account with its roles.
     *
     * @param userId user ID
     * @return the account, if it exists
     */
    public Optional<Account> findAccount(long userId) {
        List<RoleGrant> roles = roles(userId);
        return jdbc.sql("""
                        select id, username, display_name, phone, email, preferred_language, must_change_password,
                               is_active, permission_version
                        from users where id = ?""")
                .param(userId)
                .query((rs, n) -> new Account(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name"), rs.getString("phone"), rs.getString("email"),
                        rs.getString("preferred_language").trim(), rs.getBoolean("must_change_password"),
                        rs.getBoolean("is_active"), rs.getInt("permission_version"), roles))
                .optional();
    }

    /**
     * 사용자 역할 목록.
     * Roles of a user.
     *
     * @param userId user ID
     * @return role grants
     */
    public List<RoleGrant> roles(long userId) {
        return jdbc.sql("""
                        select r.code, ur.scope_type, coalesce(ur.school_id, ur.district_id, ur.province_id) as scope_id
                        from user_roles ur join roles r on r.id = ur.role_id
                        where ur.user_id = ? order by ur.id""")
                .param(userId)
                .query((rs, n) -> new RoleGrant(rs.getString("code"), rs.getString("scope_type"),
                        (Long) rs.getObject("scope_id", Long.class)))
                .list();
    }

    /**
     * 비밀번호 오류 기록 (필요하면 잠금).
     * Records a wrong password; locks the account when needed.
     *
     * <p>Counts in the database in one statement (not "read, add one, write back"), so wrong guesses sent at the
     * same moment are all counted and the lock cannot be outrun (BR-055). Reaching {@code maxFailures} locks the
     * account until {@code lockUntil} and starts the count again.
     *
     * @param userId      user ID
     * @param maxFailures wrong passwords that lock the account
     * @param lockUntil   lock end if this failure locks it
     */
    public void recordFailure(long userId, int maxFailures, Instant lockUntil) {
        jdbc.sql("""
                        update users
                        set failed_login_count = case when failed_login_count + 1 >= ? then 0 else failed_login_count + 1 end,
                            locked_until = case when failed_login_count + 1 >= ? then ? else locked_until end,
                            updated_at = current_timestamp
                        where id = ?""")
                .param(maxFailures).param(maxFailures).param(Timestamp.from(lockUntil)).param(userId)
                .update();
    }

    /**
     * 로그인 성공 기록.
     * Records a successful login — unless the account was locked meanwhile (by wrong guesses sent at the same
     * time); a right password must not clear a lock it did not see.
     *
     * @param userId user ID
     * @param now    the current time (the app's clock, as used for the lock)
     * @return {@code false} when the account is locked
     */
    public boolean recordSuccess(long userId, Instant now) {
        return jdbc.sql("""
                        update users set failed_login_count = 0, locked_until = null, last_login_at = current_timestamp,
                               updated_at = current_timestamp
                        where id = ? and (locked_until is null or locked_until <= ?)""")
                .param(userId).param(Timestamp.from(now)).update() == 1;
    }

    /**
     * 비밀번호 변경.
     * Changes the password.
     *
     * @param userId             user ID
     * @param hash               new Argon2id hash
     * @param mustChangePassword whether the user must change it at next login
     */
    public void updatePassword(long userId, String hash, boolean mustChangePassword) {
        jdbc.sql("""
                        update users set password_hash = ?, must_change_password = ?, password_changed_at = current_timestamp,
                               temporary_password_expires_at = null,
                               failed_login_count = 0, locked_until = null, updated_at = current_timestamp where id = ?""")
                .param(hash).param(mustChangePassword).param(userId).update();
        store.delete(attemptsKey(userId));
    }

    /**
     * 임시 비밀번호 발급 (다음 로그인 때 변경 필수, 기한 후 사용 불가).
     * Sets a temporary password: it must be changed at the next login and stops working at {@code expiresAt}.
     *
     * @param userId    user ID
     * @param hash      Argon2id hash of the temporary password
     * @param expiresAt when it stops working (RA-5-06)
     */
    // req: S7-T03 (RA-5-06), FR-AUTH-003
    public void setTemporaryPassword(long userId, String hash, Instant expiresAt) {
        jdbc.sql("""
                        update users set password_hash = ?, must_change_password = true, password_changed_at = current_timestamp,
                               temporary_password_expires_at = ?,
                               failed_login_count = 0, locked_until = null, updated_at = current_timestamp where id = ?""")
                .param(hash).param(Timestamp.from(expiresAt)).param(userId).update();
        store.delete(attemptsKey(userId));
    }

    /**
     * 잠금 해제.
     * Unlocks an account.
     *
     * @param userId user ID
     */
    public void unlock(long userId) {
        jdbc.sql("update users set failed_login_count = 0, locked_until = null, updated_at = current_timestamp where id = ?")
                .param(userId).update();
        store.delete(attemptsKey(userId));
    }

    /**
     * 내 정보 수정.
     * Updates profile fields.
     *
     * @param userId            user ID
     * @param displayName       display name
     * @param phone             phone (may be {@code null})
     * @param email             email (may be {@code null})
     * @param preferredLanguage {@code km} or {@code en}
     */
    public void updateProfile(long userId, String displayName, String phone, String email, String preferredLanguage) {
        jdbc.sql("""
                        update users set display_name = ?, phone = ?, email = ?, preferred_language = ?,
                               version = version + 1, updated_at = current_timestamp where id = ?""")
                .param(displayName).param(phone).param(email).param(preferredLanguage).param(userId).update();
    }

    /**
     * 사용자 이름 사용 여부.
     * Tells whether a username is taken.
     *
     * @param username username (case-insensitive)
     * @return {@code true} when taken
     */
    public boolean usernameTaken(String username) {
        return jdbc.sql("select count(*) from users where lower(username) = lower(?)")
                .param(username).query(Integer.class).single() > 0;
    }

    /**
     * 새 사용자 저장.
     * Inserts a new user.
     *
     * @param username          username
     * @param passwordHash      Argon2id hash
     * @param displayName       display name
     * @param phone             phone or {@code null}
     * @param email             email or {@code null}
     * @param preferredLanguage {@code km} or {@code en}
     * @param expiresAt         when the (temporary) password stops working, or {@code null} for no limit
     * @return the new user ID
     */
    // req: FR-AUTH-003, S7-T03 (RA-5-06)
    public long insert(String username, String passwordHash, String displayName, String phone, String email,
            String preferredLanguage, Instant expiresAt) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into users (username, password_hash, display_name, phone, email, preferred_language,
                                           must_change_password, temporary_password_expires_at)
                        values (?, ?, ?, ?, ?, ?, true, ?)""")
                .param(username).param(passwordHash).param(displayName).param(phone).param(email)
                .param(preferredLanguage).param(expiresAt == null ? null : Timestamp.from(expiresAt))
                .update(keys, "id");
        return keys.getKeyAs(Long.class);
    }

    static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
