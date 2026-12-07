package kh.sms.auth.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.web.ProblemWriter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;

/**
 * 보안 오류 → 카탈로그 코드 (UNAUTHENTICATED / TOKEN_EXPIRED / FORBIDDEN / CSRF_INVALID).
 * Maps security failures to catalog codes: {@code UNAUTHENTICATED}, {@code TOKEN_EXPIRED} (the frontend
 * then refreshes silently), {@code FORBIDDEN}, {@code CSRF_INVALID}.
 */
// req: API §2.3, Appendix A.3/A.4
@Component
public class SecurityProblemHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ProblemWriter problems;

    /**
     * 생성자.
     * Creates the handlers.
     *
     * @param problems error writer
     */
    public SecurityProblemHandlers(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        ErrorCode code = ex instanceof StaleTokenException || expired(ex)
                ? ErrorCode.TOKEN_EXPIRED : ErrorCode.UNAUTHENTICATED;
        problems.write(request, response, code, Map.of(), Map.of());
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException {
        ErrorCode code = ex instanceof CsrfException ? ErrorCode.CSRF_INVALID : ErrorCode.FORBIDDEN;
        problems.write(request, response, code, Map.of(), Map.of());
    }

    private static boolean expired(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().toLowerCase(java.util.Locale.ROOT).contains("expired")) {
                return true;
            }
        }
        return false;
    }
}
