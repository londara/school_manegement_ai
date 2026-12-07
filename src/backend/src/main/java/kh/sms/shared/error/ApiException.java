package kh.sms.shared.error;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 오류 카탈로그 코드를 가진 업무 예외. RFC 9457 응답으로 변환된다.
 * Business exception carrying a catalog error code; turned into an RFC 9457 response.
 *
 * <p>Message text is never put in the exception — only the code and placeholder values (ERR-02, ERR-04).
 */
// req: API §2.3, Appendix A
public class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode code;
    private final transient Map<String, Object> args;
    private final transient List<FieldViolation> violations;
    private final transient Map<String, String> headers;

    /**
     * 자리표시자 값 없이 만든다.
     * Creates the exception without placeholder values.
     *
     * @param code catalog error code
     */
    public ApiException(ErrorCode code) {
        this(code, Map.of(), List.of(), Map.of());
    }

    /**
     * 자리표시자 값과 함께 만든다.
     * Creates the exception with placeholder values.
     *
     * @param code catalog error code
     * @param args placeholder values by name
     */
    public ApiException(ErrorCode code, Map<String, ?> args) {
        this(code, args, List.of(), Map.of());
    }

    /**
     * 모든 값을 지정해 만든다.
     * Creates the exception with all details.
     *
     * @param code       catalog error code
     * @param args       placeholder values by name
     * @param violations field problems (for {@code errors[]})
     * @param headers    extra response headers, e.g. {@code Retry-After}
     */
    public ApiException(ErrorCode code, Map<String, ?> args, List<FieldViolation> violations,
            Map<String, String> headers) {
        super(Objects.requireNonNull(code, "code").name());
        this.code = code;
        this.args = args == null ? Map.of() : Map.copyOf(args);
        this.violations = violations == null ? List.of() : List.copyOf(violations);
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    /**
     * 너무 많은 요청 오류를 만든다.
     * Creates a {@code RATE_LIMITED} error with a {@code Retry-After} header.
     *
     * @param retryAfterSeconds seconds the client must wait
     * @return the exception
     */
    // req: API §6.5, A.2 RATE_LIMITED
    public static ApiException rateLimited(long retryAfterSeconds) {
        return new ApiException(ErrorCode.RATE_LIMITED, Map.of("seconds", retryAfterSeconds), List.of(),
                Map.of("Retry-After", Long.toString(retryAfterSeconds)));
    }

    /**
     * 오류 코드.
     * Error code.
     *
     * @return the code
     */
    public ErrorCode code() {
        return code;
    }

    /**
     * 자리표시자 값.
     * Placeholder values.
     *
     * @return values by name
     */
    public Map<String, Object> args() {
        return args;
    }

    /**
     * 필드 검증 실패 목록.
     * Field problems.
     *
     * @return the violations
     */
    public List<FieldViolation> violations() {
        return violations;
    }

    /**
     * 추가 응답 헤더.
     * Extra response headers.
     *
     * @return headers by name
     */
    public Map<String, String> headers() {
        return headers;
    }
}
