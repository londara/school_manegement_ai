package kh.sms.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.ProblemFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.json.JsonMapper;

/**
 * 필터(보안·요청 제한·멱등성)에서 RFC 9457 오류 응답을 쓴다.
 * Writes RFC 9457 error responses from servlet filters (security, rate limits, idempotency),
 * where the controller exception handler cannot help.
 */
// req: API §2.3, Appendix A
@Component
public class ProblemWriter {

    private final ProblemFactory problems;
    private final LocaleResolver localeResolver;
    private final JsonMapper json;

    /**
     * 생성자.
     * Creates the writer.
     *
     * @param problems       problem factory
     * @param localeResolver request language resolver
     * @param json           JSON mapper
     */
    public ProblemWriter(ProblemFactory problems, LocaleResolver localeResolver, JsonMapper json) {
        this.problems = problems;
        this.localeResolver = localeResolver;
        this.json = json;
    }

    /**
     * 오류 응답을 쓴다.
     * Writes an error response.
     *
     * @param request  current request
     * @param response current response
     * @param code     catalog code
     * @param args     placeholder values
     * @param headers  extra headers (e.g. {@code Retry-After})
     * @throws IOException when writing fails
     */
    // req: API §2.3
    public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code,
            Map<String, ?> args, Map<String, String> headers) throws IOException {
        Locale locale = localeResolver.resolveLocale(request);
        ProblemDetail problem = problems.create(code, args, List.of(), request.getRequestURI(), locale);
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        headers.forEach(response::setHeader);
        response.getWriter().write(json.writeValueAsString(toMap(problem)));
    }

    /**
     * Problem Details 를 평평한 JSON 맵으로 바꾼다.
     * Flattens problem details into a JSON map (standard fields + extension members).
     *
     * @param problem the problem details
     * @return the map
     */
    static Map<String, Object> toMap(ProblemDetail problem) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", problem.getType().toString());
        out.put("title", problem.getTitle());
        out.put("status", problem.getStatus());
        out.put("detail", problem.getDetail());
        if (problem.getInstance() != null) {
            out.put("instance", problem.getInstance().toString());
        }
        if (problem.getProperties() != null) {
            out.putAll(problem.getProperties());
        }
        return out;
    }
}
