package kh.sms.auth.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.OptionalLong;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.ProblemWriter;
import kh.sms.shared.web.RateLimiter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 로그인 사용자 요청 제한: 분당 300 (보호자만인 계정은 60).
 * Per-user request limit for logged-in users: 300 per minute, 60 for parent-only accounts (API §6.5).
 */
// req: NFR-SEC-RATE, API §6.5
public class ApiRateLimitFilter extends OncePerRequestFilter {

    static final int USER_LIMIT = 300;
    static final int PARENT_LIMIT = 60;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final RateLimiter limiter;
    private final ProblemWriter problems;

    /**
     * 생성자.
     * Creates the filter.
     *
     * @param limiter  rate limiter
     * @param problems error writer
     */
    public ApiRateLimitFilter(RateLimiter limiter, ProblemWriter problems) {
        this.limiter = limiter;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        CurrentUser user = CurrentUsers.find().orElse(null);
        if (user != null) {
            boolean parentOnly = !user.roles().isEmpty()
                    && user.roles().stream().allMatch(r -> "PARENT".equals(r.roleCode()));
            OptionalLong wait = limiter.check("user:" + user.userId(), parentOnly ? PARENT_LIMIT : USER_LIMIT, WINDOW);
            if (wait.isPresent()) {
                String seconds = Long.toString(wait.getAsLong());
                problems.write(request, response, ErrorCode.RATE_LIMITED, Map.of("seconds", wait.getAsLong()),
                        Map.of("Retry-After", seconds));
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
