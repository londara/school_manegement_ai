package kh.sms.auth.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;

/**
 * 액세스 토큰 위치: {@code Authorization: Bearer} (텔레그램 봇·서버) 또는 쿠키 (웹).
 * Finds the access token: {@code Authorization: Bearer} header (bot / server clients) or the access cookie
 * (web). Login, refresh and CSRF endpoints ignore any token so an expired cookie never blocks them.
 */
// req: API §3, ADR-006 #4–5
public class CookieOrHeaderTokenResolver implements BearerTokenResolver {

    private static final Set<String> NO_TOKEN_PATHS = Set.of(
            "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/csrf");

    @Override
    public String resolve(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (NO_TOKEN_PATHS.contains(path) || path.startsWith("/actuator")) {
            return null;
        }
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7).trim();
        }
        return SessionCookies.cookie(request, SessionCookies.ACCESS).orElse(null);
    }
}
