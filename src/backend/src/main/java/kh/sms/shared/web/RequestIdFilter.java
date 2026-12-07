package kh.sms.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 모든 요청에 요청 ID를 붙인다 (헤더, 응답, 로그).
 * Gives every request a request ID: read from or written to {@code X-Request-Id}, and put in the log MDC.
 *
 * <p>A client-supplied ID is accepted only if it is 8–64 safe characters, so it cannot inject
 * text into logs (threat model TM-008); otherwise a new UUID is used.
 */
// req: API §2 (X-Request-Id), ERR-07, NFR-OPS-MON
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    /**
     * 요청 ID를 정하고 MDC·응답 헤더에 넣는다.
     * Decides the request ID and puts it in the MDC and the response header.
     */
    // req: API §2
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = pickId(request.getHeader(RequestIds.HEADER));
        MDC.put(RequestIds.MDC_KEY, requestId);
        response.setHeader(RequestIds.HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(RequestIds.MDC_KEY);
        }
    }

    /**
     * 클라이언트 ID가 안전하면 쓰고, 아니면 새로 만든다.
     * Uses the client's ID when it is safe, otherwise creates a new one.
     *
     * @param supplied value of the incoming header, may be {@code null}
     * @return the request ID to use
     */
    // req: TM-008
    static String pickId(String supplied) {
        if (supplied != null && SAFE_ID.matcher(supplied).matches()) {
            return supplied;
        }
        return UUID.randomUUID().toString();
    }
}
