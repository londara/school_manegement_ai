package kh.sms.auth.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.ProblemWriter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 첫 로그인: 비밀번호 변경 전에는 다른 기능 사용 불가 (PASSWORD_CHANGE_REQUIRED).
 * First login: until the temporary password is changed, everything except a few endpoints answers
 * {@code PASSWORD_CHANGE_REQUIRED} (BR-054, FR-AUTH-003).
 */
// req: FR-AUTH-003, BR-054, TC-001-04
public class PasswordChangeRequiredFilter extends OncePerRequestFilter {

    private static final Set<String> ALLOWED = Set.of(
            "GET /api/v1/me",
            "GET /api/v1/auth/csrf",
            "POST /api/v1/auth/change-password",
            "POST /api/v1/auth/logout",
            "POST /api/v1/auth/logout-all",
            "POST /api/v1/auth/refresh");

    private final ProblemWriter problems;

    /**
     * 생성자.
     * Creates the filter.
     *
     * @param problems error writer
     */
    public PasswordChangeRequiredFilter(ProblemWriter problems) {
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean mustChange = CurrentUsers.find().map(u -> u.mustChangePassword()).orElse(false);
        if (mustChange && !ALLOWED.contains(request.getMethod() + " " + request.getRequestURI())) {
            problems.write(request, response, ErrorCode.PASSWORD_CHANGE_REQUIRED, Map.of(), Map.of());
            return;
        }
        chain.doFilter(request, response);
    }
}
