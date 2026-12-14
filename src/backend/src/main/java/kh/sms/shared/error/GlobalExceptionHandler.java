package kh.sms.shared.error;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import kh.sms.shared.web.RequestIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * 모든 예외를 카탈로그 코드의 RFC 9457 응답으로 바꾼다.
 * Turns every exception into an RFC 9457 response with a catalog code.
 *
 * <p>Unexpected errors become {@code INTERNAL_ERROR} with the request ID; the stack trace goes only
 * to the log, never to the client (API §2.3, ERR-07, ERR-09).
 */
// req: API §2.3, Appendix A, NFR-SEC-INPUT
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ProblemFactory problems;

    /**
     * 생성자.
     * Creates the handler.
     *
     * @param problems problem details factory
     */
    public GlobalExceptionHandler(ProblemFactory problems) {
        this.problems = problems;
    }

    /**
     * 업무 예외 처리.
     * Handles business exceptions.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: API §2.3
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> handleApi(ApiException ex, HttpServletRequest request, Locale locale) {
        ProblemDetail body = problems.create(ex.code(), ex.args(), ex.violations(), request.getRequestURI(), locale);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.code().status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        ex.headers().forEach((name, value) -> builder.header(name, value));
        return builder.body(body);
    }

    /**
     * 요청 본문 검증 실패 처리 → {@code VALIDATION_FAILED} + 필드 오류.
     * Handles bean-validation failures as {@code VALIDATION_FAILED} with field errors.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: A.2 VALIDATION_FAILED, A.14, ERR-05
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex,
            HttpServletRequest request, Locale locale) {
        List<FieldViolation> violations = new ArrayList<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            violations.add(ValidationMapping.toViolation(fe.getField(), fe.getCode(), fe.getRejectedValue(),
                    numericArguments(fe.getArguments())));
        }
        return respond(ErrorCode.VALIDATION_FAILED, violations, request, locale);
    }

    /**
     * 읽을 수 없는 본문 처리. 모르는 필드는 {@code UNKNOWN_FIELD} 로 알려 준다.
     * Handles unreadable bodies; unknown JSON fields are reported as {@code UNKNOWN_FIELD}.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: NFR-SEC-INPUT (unknown fields rejected), A.14 UNKNOWN_FIELD
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadable(HttpMessageNotReadableException ex,
            HttpServletRequest request, Locale locale) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause instanceof UnrecognizedPropertyException unknown) {
            FieldViolation v = new FieldViolation(unknown.getPropertyName(), FieldErrorCode.UNKNOWN_FIELD,
                    Map.of());
            return respond(ErrorCode.VALIDATION_FAILED, List.of(v), request, locale);
        }
        return respond(ErrorCode.INVALID_REQUEST, List.of(), request, locale);
    }

    /**
     * 형식이 틀린 요청 처리 → {@code INVALID_REQUEST}.
     * Handles malformed requests as {@code INVALID_REQUEST}.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: A.2 INVALID_REQUEST
    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class,
            HttpMediaTypeNotSupportedException.class, HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<ProblemDetail> handleBadRequest(Exception ex, HttpServletRequest request, Locale locale) {
        return respond(ErrorCode.INVALID_REQUEST, List.of(), request, locale);
    }

    /**
     * 없는 경로 처리 → {@code NOT_FOUND}.
     * Handles unknown paths as {@code NOT_FOUND}.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: A.2 NOT_FOUND
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ProblemDetail> handleNotFound(Exception ex, HttpServletRequest request, Locale locale) {
        return respond(ErrorCode.NOT_FOUND, List.of(), request, locale);
    }

    /**
     * 업로드 크기 초과 → {@code FILE_TOO_LARGE}.
     * Handles an upload above the multipart limit as {@code FILE_TOO_LARGE}.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: A.12 FILE_TOO_LARGE, API-JOB-03
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> handleTooLarge(org.springframework.web.multipart.MaxUploadSizeExceededException ex,
            HttpServletRequest request, Locale locale) {
        long bytes = ex.getMaxUploadSize();
        long maxMb = bytes > 0 ? Math.max(1, bytes / (1024 * 1024)) : 10;
        return handleApi(new ApiException(ErrorCode.FILE_TOO_LARGE, Map.of("maxMb", maxMb)), request, locale);
    }

    /**
     * 동시 요청 경합으로 생긴 고유 키 위반 → {@code VERSION_CONFLICT} (MN-05).
     * Handles a unique-key violation as {@code VERSION_CONFLICT}: two requests changed the same thing at once and
     * this one lost (for example a re-enrollment while a transfer is cancelled, or two first publishes of a class).
     * The user reloads and tries again; a lost race is never shown as a server error. The database message is not
     * logged, because it can contain the row's values (SEC-07).
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: MN-05 (release review), A.2 VERSION_CONFLICT, ERR-07
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ResponseEntity<ProblemDetail> handleDuplicateKey(org.springframework.dao.DuplicateKeyException ex,
            HttpServletRequest request, Locale locale) {
        LOG.warn("Unique key race lost, requestId={}, path={}", RequestIds.current(), request.getRequestURI());
        return respond(ErrorCode.VERSION_CONFLICT, List.of(), request, locale);
    }

    /**
     * 예상하지 못한 오류 처리 → {@code INTERNAL_ERROR}. 스택 트레이스는 로그에만 남긴다.
     * Handles unexpected errors as {@code INTERNAL_ERROR}; the stack trace is logged, never returned.
     *
     * @param ex      the exception
     * @param request current request
     * @param locale  reader's language
     * @return the error response
     */
    // req: A.2 INTERNAL_ERROR, ERR-07, ERR-09
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request, Locale locale) {
        LOG.error("Unhandled error, requestId={}", RequestIds.current(), ex);
        return respond(ErrorCode.INTERNAL_ERROR, List.of(), request, locale);
    }

    private ResponseEntity<ProblemDetail> respond(ErrorCode code, List<FieldViolation> violations,
            HttpServletRequest request, Locale locale) {
        ProblemDetail body = problems.create(code, Map.of(), violations, request.getRequestURI(), locale);
        return ResponseEntity.status(code.status())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    /**
     * 검증 어노테이션 인자 중 숫자만 남긴다 (첫 인자는 필드 이름이라 제외).
     * Keeps only the numeric annotation arguments (the first one is the field name).
     */
    private static List<Number> numericArguments(Object[] arguments) {
        List<Number> out = new ArrayList<>();
        if (arguments == null) {
            return out;
        }
        for (Object a : arguments) {
            if (a instanceof MessageSourceResolvable) {
                continue;
            }
            if (a instanceof Number n) {
                out.add(n);
            } else if (a != null) {
                try {
                    out.add(new java.math.BigDecimal(a.toString()));
                } catch (NumberFormatException ignored) {
                    // not a number (e.g. "inclusive=true"), skip
                }
            }
        }
        return out;
    }
}
