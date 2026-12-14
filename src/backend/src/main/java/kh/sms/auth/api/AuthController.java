package kh.sms.auth.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Map;
import kh.sms.auth.application.AccountService;
import kh.sms.auth.application.LoginService;
import kh.sms.auth.application.PasswordResetService;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import org.springframework.context.i18n.LocaleContextHolder;
import kh.sms.auth.application.SessionService;
import kh.sms.auth.domain.Account;
import kh.sms.auth.security.SessionCookies;
import kh.sms.auth.security.TokenService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.security.RoleCatalogService;
import kh.sms.shared.web.RateLimiter;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로그인·갱신·로그아웃·비밀번호 변경 API.
 * Login, refresh, logout and password-change endpoints (API §9.1).
 */
// req: FR-AUTH-001..005, API-AUTH-01..05, UC-001
@Tag(name = "01 Authentication", description = "Login, refresh, logout, CSRF token, password change (API-AUTH)")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    // PM decision P-4 (2026-12-14): a whole school can share one public address, so the address limit is high and
    // the tight limit is per username and address. The account lock after 5 wrong passwords still caps guessing.
    static final int LOGIN_PER_USERNAME_AND_IP = 10;
    static final int LOGIN_PER_IP = 300;
    private static final Duration MINUTE = Duration.ofMinutes(1);
    static final int RESET_PER_USERNAME = 3;
    static final int RESET_PER_IP = 10;
    private static final Duration QUARTER = Duration.ofMinutes(15);

    /**
     * 로그인 요청.
     * Login request.
     *
     * @param username username
     * @param password password
     */
    public record LoginRequest(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 200) String password) {
    }

    /**
     * 비밀번호 변경 요청.
     * Password-change request.
     *
     * @param currentPassword current password
     * @param newPassword     new password
     */
    public record ChangePasswordRequest(@NotBlank @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 200) String newPassword) {
    }

    /**
     * 비밀번호 재설정 요청 (코드 받기).
     * Password-reset request: asks for a code on Telegram.
     *
     * @param username username
     */
    public record ResetRequest(@NotBlank @Size(max = 100) String username) {
    }

    /**
     * 비밀번호 재설정 확인.
     * Password-reset confirmation.
     *
     * @param username    username
     * @param code        6-digit code from Telegram (Khmer digits accepted)
     * @param newPassword new password
     */
    public record ResetConfirm(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 20) String code,
            @NotBlank @Size(max = 200) String newPassword) {
    }

    /**
     * 재설정 요청 응답 (계정이 있든 없든 같다).
     * Answer to a reset request; the same whether or not the account exists.
     *
     * @param message "If this account exists and has Telegram linked, a code has been sent"
     */
    public record ResetAccepted(String message) {
    }

    /**
     * CSRF 토큰 응답.
     * CSRF token response.
     *
     * @param headerName header to send the token in
     * @param token      token value (also set as the {@code XSRF-TOKEN} cookie)
     */
    public record CsrfResponse(String headerName, String token) {
    }

    private final LoginService login;
    private final SessionService sessions;
    private final AccountService accounts;
    private final SessionCookies cookies;
    private final TokenService tokens;
    private final RoleCatalogService catalog;
    private final RateLimiter limiter;
    private final PasswordResetService resets;
    private final MessageResolver messages;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param login    login checks
     * @param sessions sessions
     * @param accounts accounts
     * @param cookies  cookie helper
     * @param tokens   token service
     * @param catalog  role catalog
     * @param limiter  rate limiter
     * @param resets   password reset by Telegram
     * @param messages message texts
     */
    public AuthController(LoginService login, SessionService sessions, AccountService accounts,
            SessionCookies cookies, TokenService tokens, RoleCatalogService catalog, RateLimiter limiter,
            PasswordResetService resets, MessageResolver messages) {
        this.resets = resets;
        this.messages = messages;
        this.login = login;
        this.sessions = sessions;
        this.accounts = accounts;
        this.cookies = cookies;
        this.tokens = tokens;
        this.catalog = catalog;
        this.limiter = limiter;
    }

    /**
     * CSRF 토큰 받기 (웹 앱이 처음 한 번).
     * Returns the CSRF token; the web app calls this once before state-changing requests.
     *
     * @param token CSRF token
     * @return the token
     */
    // req: ADR-006 #5, TM-005
    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    /**
     * 로그인: 성공 시 쿠키 설정 + 내 정보.
     * Logs in; on success sets the cookies and returns the profile.
     *
     * @param body     credentials
     * @param request  request
     * @param response response
     * @return the profile
     */
    // req: FR-AUTH-001, FR-AUTH-002, NFR-SEC-RATE, API-AUTH-01
    @PostMapping("/login")
    public ResponseEntity<MeResponse> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        String ip = request.getRemoteAddr();
        limiter.enforce("login:ip:" + ip, LOGIN_PER_IP, MINUTE);
        limiter.enforce("login:user:" + body.username().toLowerCase(java.util.Locale.ROOT) + ":" + ip,
                LOGIN_PER_USERNAME_AND_IP, MINUTE);
        String userAgent = request.getHeader("User-Agent");
        LoginService.Outcome outcome = login.login(body.username(), body.password(), ip, userAgent);
        if (!outcome.success()) {
            throw new ApiException(outcome.error(), outcome.args());
        }
        SessionService.Tokens t = sessions.start(outcome.userId(), ip, userAgent);
        cookies.set(response, t.accessToken(), t.refreshToken());
        return noStore(MeResponse.of(t.account(), catalog.load()));
    }

    /**
     * 액세스 토큰 갱신 (갱신 토큰 회전).
     * Refreshes the access token and rotates the refresh token.
     *
     * @param request  request
     * @param response response
     * @return the profile
     */
    // req: FR-AUTH-004, API-AUTH-02, TC-001-07
    @PostMapping("/refresh")
    public ResponseEntity<MeResponse> refresh(HttpServletRequest request, HttpServletResponse response) {
        String raw = cookies.refreshToken(request).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        SessionService.RefreshOutcome outcome = sessions.refresh(raw, request.getRemoteAddr(),
                request.getHeader("User-Agent"));
        if (outcome.error() != null) {
            cookies.clear(response);
            throw new ApiException(outcome.error());
        }
        SessionService.Tokens t = outcome.tokens();
        cookies.set(response, t.accessToken(), t.refreshToken());
        return noStore(MeResponse.of(t.account(), catalog.load()));
    }

    /**
     * 이 기기 로그아웃.
     * Logs out this device.
     *
     * @param request  request
     * @param response response
     * @return 204
     */
    // req: FR-AUTH-005, API-AUTH-03
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        sessions.logout(cookies.refreshToken(request).orElse(null));
        cookies.clear(response);
        return ResponseEntity.noContent().build();
    }

    /**
     * 모든 기기 로그아웃.
     * Logs out every device.
     *
     * @param response response
     * @return 204
     */
    // req: FR-AUTH-005, API-AUTH-04
    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(HttpServletResponse response) {
        sessions.logoutEverywhere(CurrentUsers.require().userId(), "LOGOUT_ALL");
        cookies.clear(response);
        return ResponseEntity.noContent().build();
    }

    /**
     * 비밀번호 변경 (첫 로그인 포함).
     * Changes the password (also the forced first-login change).
     *
     * @param body     passwords
     * @param response response
     * @return the profile
     */
    // req: FR-AUTH-003, BR-054, API-AUTH-05
    @PostMapping("/change-password")
    public ResponseEntity<MeResponse> changePassword(@Valid @RequestBody ChangePasswordRequest body,
            HttpServletResponse response) {
        CurrentUser me = CurrentUsers.require();
        Account updated = accounts.changePassword(me.userId(), body.currentPassword(), body.newPassword(),
                me.sessionFamily());
        cookies.setAccess(response, tokens.issue(updated, me.sessionFamily()));
        return noStore(MeResponse.of(updated, catalog.load()));
    }

    /**
     * 비밀번호 재설정 코드 요청 (텔레그램, SMS 없음). 항상 202.
     * Asks for a password-reset code by Telegram. Always {@code 202} with the same text (no account enumeration).
     *
     * @param body    username
     * @param request request (client address for the rate limit)
     * @return 202
     */
    // req: FR-AUTH-006, BR-058, API-AUTH-06, NFR-SEC-RATE
    @PostMapping("/password-reset/request")
    public ResponseEntity<ResetAccepted> requestReset(@Valid @RequestBody ResetRequest body,
            HttpServletRequest request) {
        limiter.enforce("pwreset:ip:" + request.getRemoteAddr(), RESET_PER_IP, QUARTER);
        limiter.enforce("pwreset:user:" + body.username().strip().toLowerCase(java.util.Locale.ROOT),
                RESET_PER_USERNAME, QUARTER);
        resets.request(body.username());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new ResetAccepted(messages.resolve("auth.passwordReset.sent", Map.of(),
                        LocaleContextHolder.getLocale())));
    }

    /**
     * 코드 + 새 비밀번호로 재설정. 모든 기기 로그아웃.
     * Resets the password with the Telegram code; every device is logged out.
     *
     * @param body    username, code, new password
     * @param request request (client address for the rate limit)
     * @return 204
     */
    // req: FR-AUTH-006, API-AUTH-07, NFR-SEC-RATE
    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirmReset(@Valid @RequestBody ResetConfirm body, HttpServletRequest request) {
        limiter.enforce("pwreset:confirm:ip:" + request.getRemoteAddr(), RESET_PER_IP, QUARTER);
        resets.confirm(body.username(), KhmerDigits.toWestern(body.code()), body.newPassword());
        return ResponseEntity.noContent().build();
    }

    static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    static Map<String, Object> none() {
        return Map.of();
    }
}
