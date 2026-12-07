package kh.sms.auth.security;

import java.time.Duration;
import java.util.Collection;
import kh.sms.shared.redis.FastStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 사용자별 권한 버전: 바뀌면 이전 액세스 토큰은 거부된다.
 * Per-user permission version; when it changes, older access tokens are rejected (ADR-006 #7).
 *
 * <p>Bumped on role changes, logout everywhere, password change and disabling the account. Read on every
 * request from the fast store (60 s), falling back to the database.
 */
// req: FR-AUTH-005, FR-ADM-002/003, ADR-006 #7
@Component
public class PermissionVersions {

    private static final Duration TTL = Duration.ofSeconds(60);
    /** Version reported for disabled or missing users: never matches a token. */
    static final int INACTIVE = -1;

    private final FastStore store;
    private final JdbcClient jdbc;

    /**
     * 생성자.
     * Creates the component.
     *
     * @param store key-value store
     * @param jdbc  JDBC client
     */
    public PermissionVersions(FastStore store, JdbcClient jdbc) {
        this.store = store;
        this.jdbc = jdbc;
    }

    private static String key(long userId) {
        return "pv:" + userId;
    }

    /**
     * 현재 권한 버전 (비활성 사용자는 -1).
     * Current permission version; -1 for disabled or missing users.
     *
     * @param userId user ID
     * @return the version
     */
    // req: ADR-006 #7
    public int current(long userId) {
        return store.get(key(userId)).map(Integer::parseInt).orElseGet(() -> {
            int v = jdbc.sql("select case when is_active then permission_version else -1 end from users where id = ?")
                    .param(userId).query(Integer.class).optional().orElse(INACTIVE);
            store.put(key(userId), Integer.toString(v), TTL);
            return v;
        });
    }

    /**
     * 권한 버전을 올린다 (현재 트랜잭션 안에서; 커밋 후 캐시 삭제).
     * Bumps the version inside the current transaction; the cached value is dropped after commit.
     *
     * @param userIds user IDs
     */
    // req: ADR-006 #7
    public void bump(Collection<Long> userIds) {
        for (Long id : userIds) {
            jdbc.sql("update users set permission_version = permission_version + 1, updated_at = current_timestamp"
                    + " where id = ?").param(id).update();
        }
        Runnable evict = () -> userIds.forEach(id -> store.delete(key(id)));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict.run();
                }
            });
        } else {
            evict.run();
        }
    }
}
