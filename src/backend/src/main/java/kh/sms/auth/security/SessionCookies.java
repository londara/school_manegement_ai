package kh.sms.auth.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import kh.sms.shared.security.SecurityProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 로그인 쿠키: HttpOnly, Secure, SameSite=Lax. 토큰은 localStorage 에 두지 않는다.
 * Login cookies: HttpOnly, Secure, SameSite=Lax — tokens never go to localStorage (API §3, ADR-006 #4).
 *
 * <ul>
 *   <li>{@code __Host-sms_at} — access token, path {@code /}, 15 minutes</li>
 *   <li>{@code __Secure-sms_rt} — refresh token, path {@code /api/v1/auth} only, 30 days</li>
 * </ul>
 */
// req: FR-AUTH-004/005, NFR-SEC-AUTH, ADR-006 #4
@Component
public class SessionCookies {

    /** Access token cookie. */
    public static final String ACCESS = "__Host-sms_at";
    /** Refresh token cookie. */
    public static final String REFRESH = "__Secure-sms_rt";
    /** Path of the refresh cookie: sent only to the auth endpoints. */
    public static final String REFRESH_PATH = "/api/v1/auth";

    private final SecurityProperties props;

    /**
     * 생성자.
     * Creates the helper.
     *
     * @param props security settings
     */
    public SessionCookies(SecurityProperties props) {
        this.props = props;
    }

    /**
     * 두 쿠키를 설정한다.
     * Sets both cookies.
     *
     * @param response     response
     * @param accessToken  access token
     * @param refreshToken refresh token (raw value)
     */
    public void set(HttpServletResponse response, String accessToken, String refreshToken) {
        setAccess(response, accessToken);
        add(response, REFRESH, refreshToken, REFRESH_PATH, props.session().refreshTtl());
    }

    /**
     * 액세스 쿠키만 설정한다 (비밀번호 변경 후).
     * Sets only the access cookie (e.g. after a password change).
     *
     * @param response    response
     * @param accessToken access token
     */
    public void setAccess(HttpServletResponse response, String accessToken) {
        add(response, ACCESS, accessToken, "/", props.jwt().accessTtl());
    }

    /**
     * 두 쿠키를 지운다 (로그아웃).
     * Clears both cookies (logout).
     *
     * @param response response
     */
    public void clear(HttpServletResponse response) {
        add(response, ACCESS, "", "/", Duration.ZERO);
        add(response, REFRESH, "", REFRESH_PATH, Duration.ZERO);
    }

    /**
     * 요청에서 갱신 토큰을 읽는다.
     * Reads the refresh token from the request.
     *
     * @param request request
     * @return the raw refresh token, if present
     */
    public Optional<String> refreshToken(HttpServletRequest request) {
        return cookie(request, REFRESH);
    }

    /**
     * 요청에서 쿠키 값을 읽는다.
     * Reads a cookie value.
     *
     * @param request request
     * @param name    cookie name
     * @return the value, if present and not empty
     */
    public static Optional<String> cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie c : cookies) {
            if (name.equals(c.getName()) && c.getValue() != null && !c.getValue().isEmpty()) {
                return Optional.of(c.getValue());
            }
        }
        return Optional.empty();
    }

    private void add(HttpServletResponse response, String name, String value, String path, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(props.session().secureCookie())
                .sameSite("Lax")
                .path(path)
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
