package kh.sms.auth.infrastructure;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 로그인 시도 기록 (성공·실패 모두).
 * Records every login attempt, successful or not (DB design §4.4).
 */
// req: FR-AUTH-001/002, NFR-SEC-AUTH
@Repository
public class LoginHistoryRepository {

    private final JdbcClient jdbc;

    /**
     * 생성자.
     * Creates the repository.
     *
     * @param jdbc JDBC client
     */
    public LoginHistoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 시도 기록.
     * Records one attempt.
     *
     * @param userId        user ID, {@code null} for unknown usernames
     * @param usernameTried username as typed (truncated to 100)
     * @param success       success flag
     * @param failureReason WRONG_PASSWORD, LOCKED, DISABLED, UNKNOWN_USER or {@code null}
     * @param ip            IP address
     * @param userAgent     user agent (truncated to 300)
     */
    public void record(Long userId, String usernameTried, boolean success, String failureReason, String ip,
            String userAgent) {
        jdbc.sql("""
                        insert into login_history (user_id, username_tried, success, failure_reason, ip_address, user_agent)
                        values (?, ?, ?, ?, ?, ?)""")
                .param(userId).param(truncate(usernameTried, 100)).param(success).param(failureReason)
                .param(truncate(ip, 45)).param(truncate(userAgent, 300))
                .update();
    }

    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
