package kh.sms.auth.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kh.sms.shared.db.DatabaseKind;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 세션(갱신 토큰) 저장소. 토큰은 SHA-256 해시로만 저장한다.
 * Session (refresh token) repository; tokens are stored only as SHA-256 hashes (ADR-006 #3).
 */
// req: FR-AUTH-004/005, NFR-SEC-AUTH, DB design §4.4
@Repository
public class SessionRepository {

    /**
     * 세션 한 행.
     * One session row.
     *
     * @param id           session ID
     * @param userId       user ID
     * @param familyId     session family (one device)
     * @param expiresAt    expiry
     * @param revokedAt    revoke time or {@code null}
     * @param revokeReason why it was revoked
     */
    public record SessionRow(long id, long userId, UUID familyId, Instant expiresAt, Instant revokedAt,
            String revokeReason) {
    }

    /**
     * 활성 세션 목록 항목.
     * Active session for the "my devices" list.
     *
     * @param id         session ID
     * @param familyId   session family
     * @param deviceName device name
     * @param ipAddress  IP address
     * @param createdAt  login time of the device
     * @param lastUsedAt last refresh
     */
    public record ActiveSession(long id, UUID familyId, String deviceName, String ipAddress, Instant createdAt,
            Instant lastUsedAt) {
    }

    /** Advisory lock class of session families (the audit chain uses 7101). */
    static final int FAMILY_LOCK_CLASS = 7102;

    private final JdbcClient jdbc;
    private final DatabaseKind database;

    /**
     * 생성자.
     * Creates the repository.
     *
     * @param jdbc     JDBC client
     * @param database database kind (advisory locks on PostgreSQL)
     */
    public SessionRepository(JdbcClient jdbc, DatabaseKind database) {
        this.jdbc = jdbc;
        this.database = database;
    }

    /**
     * 세션 생성.
     * Creates a session.
     *
     * @param userId     user ID
     * @param familyId   session family
     * @param tokenHash  SHA-256 hex of the refresh token
     * @param deviceName device name
     * @param ip         IP address
     * @param userAgent  user agent
     * @param familyStart when the family started (kept on rotation for the device list)
     * @param expiresAt  expiry
     * @return the session ID
     */
    public long create(long userId, UUID familyId, String tokenHash, String deviceName, String ip, String userAgent,
            Instant familyStart, Instant expiresAt) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into user_sessions (user_id, family_id, refresh_token_hash, device_name, ip_address,
                                                   user_agent, created_at, last_used_at, expires_at)
                        values (?, ?, ?, ?, ?, ?, ?, current_timestamp, ?)""")
                .param(userId).param(familyId).param(tokenHash).param(deviceName).param(ip).param(userAgent)
                .param(Timestamp.from(familyStart)).param(Timestamp.from(expiresAt))
                .update(keys, "id");
        return keys.getKeyAs(Long.class);
    }

    /**
     * 토큰 해시로 세션 조회.
     * Finds a session by token hash.
     *
     * @param tokenHash SHA-256 hex
     * @return the session
     */
    public Optional<SessionRow> findByHash(String tokenHash) {
        return jdbc.sql("""
                        select id, user_id, family_id, expires_at, revoked_at, revoke_reason
                        from user_sessions where refresh_token_hash = ?""")
                .param(tokenHash)
                .query((rs, n) -> new SessionRow(rs.getLong("id"), rs.getLong("user_id"),
                        rs.getObject("family_id", UUID.class), rs.getTimestamp("expires_at").toInstant(),
                        AccountRepository.toInstant(rs.getTimestamp("revoked_at")), rs.getString("revoke_reason")))
                .optional();
    }

    /**
     * 가족의 시작 시각 (기기 목록 표시용).
     * Start time of a session family.
     *
     * @param familyId family
     * @return the earliest creation time
     */
    public Instant familyStart(UUID familyId) {
        return jdbc.sql("select min(created_at) from user_sessions where family_id = ?")
                .param(familyId).query(Timestamp.class).single().toInstant();
    }

    /**
     * 세션 하나 폐기.
     * Revokes one session.
     *
     * @param sessionId session ID
     * @param reason    reason code
     * @return 1 if this call revoked it, 0 if it was already revoked (e.g. a refresh at the same moment)
     */
    public int revoke(long sessionId, String reason) {
        return jdbc.sql("update user_sessions set revoked_at = current_timestamp, revoke_reason = ? "
                + "where id = ? and revoked_at is null").param(reason).param(sessionId).update();
    }

    /**
     * 가족 전체 폐기 (재사용 탐지·로그아웃).
     * Revokes a whole family (reuse detected, logout).
     *
     * @param familyId family
     * @param reason   reason code
     * @return revoked rows
     */
    public int revokeFamily(UUID familyId, String reason) {
        lockFamily(familyId);
        return jdbc.sql("update user_sessions set revoked_at = current_timestamp, revoke_reason = ? "
                + "where family_id = ? and revoked_at is null").param(reason).param(familyId).update();
    }

    /**
     * 기기 세션(가족) 잠금.
     * Locks a device session (family) until the transaction ends, so a refresh and a revocation of the same family
     * run one after the other (release re-review N-01). Revocations lock before they update; in READ COMMITTED their
     * update then also sees a token that the refresh made.
     *
     * <p>On PostgreSQL the lock is an advisory lock on the family ID, which no row deletion can take away. Locking
     * the family's oldest row did not hold when the retention job deleted that row at the same moment (review
     * N3-05). H2 (tests only) has no advisory locks and keeps the row lock.
     *
     * @param familyId family
     */
    // req: TM-002, release re-review N-01, N3-05
    public void lockFamily(UUID familyId) {
        if (database.postgres()) {
            jdbc.sql("select 1 from (select pg_advisory_xact_lock(?, hashtext(?))) l")
                    .param(FAMILY_LOCK_CLASS).param(familyId.toString()).query(Integer.class).single();
            return;
        }
        jdbc.sql("""
                        select id from user_sessions
                        where id = (select min(id) from user_sessions where family_id = ?) for update""")
                .param(familyId).query(Long.class).list();
    }

    /**
     * 기기 세션에 살아 있는 토큰이 있는지.
     * Whether the family still has a live (not revoked, not expired) token.
     *
     * @param familyId family
     * @return {@code true} if one is live
     */
    // req: TM-002, release re-review N-01
    public boolean familyLive(UUID familyId) {
        return jdbc.sql("""
                        select count(*) from user_sessions
                        where family_id = ? and revoked_at is null and expires_at > current_timestamp""")
                .param(familyId).query(Integer.class).single() > 0;
    }

    /**
     * 사용자의 모든 세션 폐기 (지정 가족 제외 가능).
     * Revokes all sessions of a user, optionally keeping one family.
     *
     * @param userId     user ID
     * @param reason     reason code
     * @param keepFamily family to keep, or {@code null}
     */
    public void revokeAllForUser(long userId, String reason, UUID keepFamily) {
        // the families' first rows, as a refresh locks them (N-01): a refresh in flight finishes first, and the
        // update below then also sees the token it made
        jdbc.sql("""
                        select id from user_sessions
                        where id in (select min(id) from user_sessions where user_id = ? group by family_id)
                        for update""").param(userId).query(Long.class).list();
        if (keepFamily == null) {
            jdbc.sql("update user_sessions set revoked_at = current_timestamp, revoke_reason = ? "
                    + "where user_id = ? and revoked_at is null").param(reason).param(userId).update();
        } else {
            jdbc.sql("update user_sessions set revoked_at = current_timestamp, revoke_reason = ? "
                    + "where user_id = ? and revoked_at is null and family_id <> ?")
                    .param(reason).param(userId).param(keepFamily).update();
        }
    }

    /**
     * 활성 세션 목록 (기기별 최신 1행).
     * Active sessions of a user (one row per device).
     *
     * @param userId user ID
     * @return active sessions
     */
    public List<ActiveSession> listActive(long userId) {
        return jdbc.sql("""
                        select id, family_id, device_name, ip_address, created_at, last_used_at
                        from user_sessions
                        where user_id = ? and revoked_at is null and expires_at > current_timestamp
                        order by created_at desc""")
                .param(userId)
                .query((rs, n) -> new ActiveSession(rs.getLong("id"), rs.getObject("family_id", UUID.class),
                        rs.getString("device_name"), rs.getString("ip_address"),
                        rs.getTimestamp("created_at").toInstant(),
                        AccountRepository.toInstant(rs.getTimestamp("last_used_at"))))
                .list();
    }

    /**
     * 사용자의 세션 가족 조회 (본인 세션인지 확인).
     * Finds the family of a session that belongs to the user.
     *
     * @param userId    user ID
     * @param sessionId session ID
     * @return the family, if the session belongs to the user
     */
    public Optional<UUID> familyOf(long userId, long sessionId) {
        return jdbc.sql("select family_id from user_sessions where id = ? and user_id = ?")
                .param(sessionId).param(userId).query(UUID.class).optional();
    }
}
