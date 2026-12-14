package kh.sms.auth.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kh.sms.auth.domain.Account;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.auth.infrastructure.SessionRepository;
import kh.sms.auth.infrastructure.SessionRepository.SessionRow;
import kh.sms.auth.security.PermissionVersions;
import kh.sms.auth.security.TokenService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 세션: 로그인 시 생성, 갱신 시 회전, 재사용 탐지, 로그아웃.
 * Sessions: created at login, rotated on every refresh, reuse detection, logout (ADR-006 #3).
 */
// req: FR-AUTH-004, FR-AUTH-005, TC-001-07, TM-002
@Service
public class SessionService {

    /**
     * 발급된 토큰.
     * Issued tokens.
     *
     * @param account      the account
     * @param accessToken  access token (JWT)
     * @param refreshToken refresh token (raw, only ever sent as a cookie)
     * @param family       session family
     */
    public record Tokens(Account account, String accessToken, String refreshToken, UUID family) {
    }

    /**
     * 갱신 결과 (실패해도 폐기는 커밋해야 하므로 예외 대신 결과).
     * Refresh result; an outcome instead of an exception so revocations are committed.
     *
     * @param tokens new tokens on success
     * @param error  error code on failure
     */
    public record RefreshOutcome(Tokens tokens, ErrorCode error) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * A refresh token replaced less than this long ago may be used once more without counting as theft: the answer
     * carrying its successor can be lost on a weak mobile network, and two tabs can refresh together (MJ-01).
     */
    static final java.time.Duration REUSE_GRACE = java.time.Duration.ofSeconds(30);

    private final SessionRepository sessions;
    private final AccountRepository accounts;
    private final TokenService tokens;
    private final PermissionVersions versions;
    private final SecurityProperties props;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param sessions sessions
     * @param accounts accounts
     * @param tokens   token service
     * @param versions permission versions
     * @param props    security settings
     */
    public SessionService(SessionRepository sessions, AccountRepository accounts, TokenService tokens,
            PermissionVersions versions, SecurityProperties props) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.tokens = tokens;
        this.versions = versions;
        this.props = props;
    }

    /**
     * 새 기기 세션을 시작한다 (로그인 성공 후).
     * Starts a new device session after a successful login.
     *
     * @param userId    user ID
     * @param ip        IP address
     * @param userAgent user agent
     * @return the tokens
     */
    // req: FR-AUTH-004
    @Transactional
    public Tokens start(long userId, String ip, String userAgent) {
        Account account = accounts.findAccount(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        UUID family = UUID.randomUUID();
        Instant now = Instant.now();
        String refresh = newRefreshToken();
        sessions.create(userId, family, sha256(refresh), deviceName(userAgent), ip, userAgent, now,
                now.plus(props.session().refreshTtl()));
        return new Tokens(account, tokens.issue(account, family), refresh, family);
    }

    /**
     * 갱신 토큰 회전. 이미 회전된 토큰이 다시 오면 기기 세션 전체를 폐기한다.
     * Rotates a refresh token. If an already-rotated token comes back, the whole device session is revoked
     * (reuse detection, TM-002).
     *
     * @param rawRefresh refresh token from the cookie
     * @param ip         IP address
     * @param userAgent  user agent
     * @return the outcome
     */
    // req: FR-AUTH-004, TC-001-07, release review MJ-01
    @Transactional
    public RefreshOutcome refresh(String rawRefresh, String ip, String userAgent) {
        String hash = sha256(rawRefresh);
        Optional<SessionRow> found = sessions.findByHash(hash);
        if (found.isEmpty()) {
            return new RefreshOutcome(null, ErrorCode.UNAUTHENTICATED);
        }
        // N-01: one refresh or revocation of a device session at a time; the row is read again under the lock
        sessions.lockFamily(found.get().familyId());
        SessionRow s = sessions.findByHash(hash).orElseThrow();
        Instant now = Instant.now();
        if (s.revokedAt() != null) {
            if (!"ROTATED".equals(s.revokeReason())) {
                return new RefreshOutcome(null, ErrorCode.SESSION_REVOKED);
            }
            if (s.revokedAt().isBefore(now.minus(REUSE_GRACE))) {
                // an old token used again long after it was replaced: treat as stolen (TM-002)
                sessions.revokeFamily(s.familyId(), "REUSE_DETECTED");
                versions.bump(Set.of(s.userId()));
                return new RefreshOutcome(null, ErrorCode.SESSION_REVOKED);
            }
            // Just replaced: the answer with the new token was lost on a weak network, or another tab refreshed at
            // the same moment. Give this device a token again instead of logging it out (release review MJ-01).
            // The other successor is not revoked: with two answers in flight the browser may keep either cookie.
            // But only while the device session is still live: after a logout, "log out everywhere", a password
            // change or reuse detection, the rotated token keeps its ROTATED reason and must not revive it (N-01).
            if (!sessions.familyLive(s.familyId())) {
                return new RefreshOutcome(null, ErrorCode.SESSION_REVOKED);
            }
        }
        if (!s.expiresAt().isAfter(now)) {
            return new RefreshOutcome(null, ErrorCode.UNAUTHENTICATED);
        }
        Account account = accounts.findAccount(s.userId()).orElse(null);
        if (account == null || !account.active()) {
            sessions.revokeFamily(s.familyId(), "ACCOUNT_DISABLED");
            return new RefreshOutcome(null, ErrorCode.UNAUTHENTICATED);
        }
        if (s.revokedAt() == null) {
            sessions.revoke(s.id(), "ROTATED");   // read under the family lock: always 1 row
        }
        String refresh = newRefreshToken();
        sessions.create(s.userId(), s.familyId(), sha256(refresh), deviceName(userAgent), ip, userAgent,
                sessions.familyStart(s.familyId()), now.plus(props.session().refreshTtl()));
        return new RefreshOutcome(new Tokens(account, tokens.issue(account, s.familyId()), refresh, s.familyId()),
                null);
    }

    /**
     * 이 기기 로그아웃.
     * Logs out this device.
     *
     * @param rawRefresh refresh token from the cookie (may be {@code null})
     */
    // req: FR-AUTH-005
    @Transactional
    public void logout(String rawRefresh) {
        if (rawRefresh != null) {
            sessions.findByHash(sha256(rawRefresh)).ifPresent(s -> sessions.revokeFamily(s.familyId(), "LOGOUT"));
        }
    }

    /**
     * 모든 기기 로그아웃: 세션 폐기 + 이전 액세스 토큰 무효화.
     * Logs out every device: revokes all sessions and invalidates older access tokens.
     *
     * @param userId user ID
     * @param reason reason code
     */
    // req: FR-AUTH-005, FR-AUTH-007
    @Transactional
    public void logoutEverywhere(long userId, String reason) {
        sessions.revokeAllForUser(userId, reason, null);
        versions.bump(Set.of(userId));
    }

    /**
     * 내 활성 기기 목록.
     * Active devices of a user.
     *
     * @param userId user ID
     * @return active sessions
     */
    // req: FR-AUTH-005 (API-AUTH-10)
    @Transactional(readOnly = true)
    public List<SessionRepository.ActiveSession> active(long userId) {
        return sessions.listActive(userId);
    }

    /**
     * 내 기기 하나 로그아웃.
     * Ends one of the user's device sessions.
     *
     * @param userId    user ID
     * @param sessionId session ID
     */
    // req: FR-AUTH-005 (API-AUTH-11)
    @Transactional
    public void endSession(long userId, long sessionId) {
        UUID family = sessions.familyOf(userId, sessionId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        sessions.revokeFamily(family, "LOGOUT");
    }

    /**
     * 현재 기기를 뺀 모든 세션 폐기 (비밀번호 변경 후).
     * Revokes all other device sessions (after a password change).
     *
     * @param userId     user ID
     * @param keepFamily family of the current device
     */
    @Transactional
    public void endOtherSessions(long userId, UUID keepFamily) {
        sessions.revokeAllForUser(userId, "PASSWORD_CHANGED", keepFamily);
    }

    static String newRefreshToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String deviceName(String userAgent) {
        if (userAgent == null) {
            return "Unknown device";
        }
        String os = userAgent.contains("Android") ? "Android"
                : userAgent.contains("iPhone") || userAgent.contains("iPad") ? "iOS"
                : userAgent.contains("Windows") ? "Windows"
                : userAgent.contains("Mac OS") ? "macOS"
                : userAgent.contains("Linux") ? "Linux" : "Other";
        String browser = userAgent.contains("Edg/") ? "Edge"
                : userAgent.contains("Chrome/") ? "Chrome"
                : userAgent.contains("Firefox/") ? "Firefox"
                : userAgent.contains("Safari/") ? "Safari"
                : userAgent.contains("Telegram") ? "Telegram" : "App";
        return os + " – " + browser;
    }
}
