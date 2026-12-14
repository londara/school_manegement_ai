package kh.sms.shared.error;

import org.springframework.http.HttpStatus;

/**
 * API 오류 코드 목록 (API 요구사항 부록 A).
 * API error codes from the error message catalog (API_REQUIREMENTS Appendix A).
 *
 * <p>Each code has a fixed HTTP status. Its Khmer and English text is the message key
 * {@code error.<CODE>} in {@code i18n/messages_*.properties}. A new code must be added to the
 * catalog before it is used (API §2.3). Groups A.2–A.4 are implemented in Sprint 1; later groups
 * are added in the sprint that needs them.
 */
// req: API Appendix A.2–A.4, NFR-USE-01
public enum ErrorCode {

    // A.2 General
    INVALID_REQUEST(HttpStatus.BAD_REQUEST),
    VALIDATION_FAILED(HttpStatus.UNPROCESSABLE_CONTENT),
    SCOPE_REQUIRED(HttpStatus.BAD_REQUEST),
    NOT_FOUND(HttpStatus.NOT_FOUND),
    VERSION_CONFLICT(HttpStatus.CONFLICT),
    REQUEST_IN_PROGRESS(HttpStatus.CONFLICT),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    MAINTENANCE(HttpStatus.SERVICE_UNAVAILABLE),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_CONTENT),
    /** A repeated request whose first answer held a temporary password: done, not shown again (review MJ-02). */
    REQUEST_ALREADY_DONE(HttpStatus.CONFLICT),

    // A.3 Login and account
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED),
    SESSION_REVOKED(HttpStatus.UNAUTHORIZED),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    ACCOUNT_LOCKED(HttpStatus.LOCKED),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN),
    /** RA-5-06: the temporary password is older than app.security.password.temporary-ttl; ask for a new one. */
    TEMP_PASSWORD_EXPIRED(HttpStatus.UNAUTHORIZED),
    PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN),
    WRONG_CURRENT_PASSWORD(HttpStatus.UNPROCESSABLE_CONTENT),
    WEAK_PASSWORD(HttpStatus.UNPROCESSABLE_CONTENT),
    PASSWORD_SAME_AS_OLD(HttpStatus.UNPROCESSABLE_CONTENT),
    INVALID_CODE(HttpStatus.UNPROCESSABLE_CONTENT),
    CODE_ATTEMPTS_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),
    CSRF_INVALID(HttpStatus.FORBIDDEN),

    // A.4 Permissions
    FORBIDDEN(HttpStatus.FORBIDDEN),
    NOT_ASSIGNED_TO_CLASS(HttpStatus.FORBIDDEN),
    NOT_ASSIGNED_TO_SUBJECT(HttpStatus.FORBIDDEN),
    ROLE_NOT_ALLOWED(HttpStatus.FORBIDDEN),
    ROLE_SCOPE_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT),
    SENSITIVE_DATA_FORBIDDEN(HttpStatus.FORBIDDEN),
    ROLE_ALREADY_ASSIGNED(HttpStatus.CONFLICT),

    // A.5 Schools, users, staff, students (codes used from Sprint 1 Part B)
    DUPLICATE_CODE(HttpStatus.CONFLICT),
    USERNAME_TAKEN(HttpStatus.CONFLICT),
    ACCOUNT_EXISTS(HttpStatus.CONFLICT),
    STUDENT_LOGIN_NOT_ALLOWED(HttpStatus.UNPROCESSABLE_CONTENT),
    CANNOT_DISABLE_SELF(HttpStatus.UNPROCESSABLE_CONTENT),
    STAFF_ALREADY_ASSIGNED(HttpStatus.CONFLICT),
    SCHOOL_INACTIVE(HttpStatus.CONFLICT),
    POSSIBLE_DUPLICATE_STUDENT(HttpStatus.CONFLICT),
    PRIMARY_GUARDIAN_EXISTS(HttpStatus.CONFLICT),
    GUARDIAN_ALREADY_LINKED(HttpStatus.CONFLICT),

    // A.6 Academic calendar and curriculum (Sprint 2 Part B)
    NO_CURRENT_YEAR(HttpStatus.CONFLICT),
    INVALID_DATE_RANGE(HttpStatus.UNPROCESSABLE_CONTENT),
    ACADEMIC_YEAR_OVERLAP(HttpStatus.UNPROCESSABLE_CONTENT),
    MENTION_BANDS_INVALID(HttpStatus.UNPROCESSABLE_CONTENT),
    CURRICULUM_IN_USE(HttpStatus.CONFLICT),

    // A.7 Classes and enrollments (Sprint 2 Part C)
    CLASS_NAME_TAKEN(HttpStatus.CONFLICT),
    ALREADY_ENROLLED(HttpStatus.CONFLICT),
    ENROLLMENT_NOT_ACTIVE(HttpStatus.CONFLICT),
    /** BR-013: the student already has a transfer waiting for the receiving school. */
    TRANSFER_PENDING(HttpStatus.CONFLICT),
    /** The transfer was already accepted, rejected or cancelled (by someone else just now). */
    TRANSFER_NOT_PENDING(HttpStatus.CONFLICT),
    /** A prior year record for that year and grade exists. */
    PRIOR_YEAR_EXISTS(HttpStatus.CONFLICT),
    /** The student already has a result for that year and exam. */
    NATIONAL_EXAM_EXISTS(HttpStatus.CONFLICT),
    /** No student with that code at the school (imports). */
    STUDENT_CODE_NOT_FOUND(HttpStatus.UNPROCESSABLE_CONTENT),
    GRADE_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT),
    LEAVE_REASON_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT),
    TEACHER_NOT_IN_SCHOOL(HttpStatus.UNPROCESSABLE_CONTENT),

    // A.8 Attendance (Sprint 3)
    ATTENDANCE_DATE_IN_FUTURE(HttpStatus.UNPROCESSABLE_CONTENT),
    ATTENDANCE_TOO_OLD(HttpStatus.UNPROCESSABLE_CONTENT),
    ATTENDANCE_OUTSIDE_YEAR(HttpStatus.UNPROCESSABLE_CONTENT),
    ATTENDANCE_NOT_SCHOOL_DAY(HttpStatus.UNPROCESSABLE_CONTENT),
    STUDENT_NOT_IN_CLASS(HttpStatus.UNPROCESSABLE_CONTENT),

    // A.9 Scores (Sprint 4)
    SCORE_OUT_OF_RANGE(HttpStatus.UNPROCESSABLE_CONTENT),
    SCORE_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT),
    SCORE_WITH_ABSENT(HttpStatus.UNPROCESSABLE_CONTENT),
    SCORE_TOO_MANY_DECIMALS(HttpStatus.UNPROCESSABLE_CONTENT),
    SUBJECT_NOT_IN_CURRICULUM(HttpStatus.UNPROCESSABLE_CONTENT),
    PERIOD_LOCKED(HttpStatus.CONFLICT),
    PERIOD_WRONG_YEAR(HttpStatus.UNPROCESSABLE_CONTENT),

    // A.10 Results (Sprint 4)
    SCORES_INCOMPLETE(HttpStatus.CONFLICT),
    PERIOD_NOT_LOCKED(HttpStatus.CONFLICT),
    CALCULATION_IN_PROGRESS(HttpStatus.CONFLICT),
    YEAR_NOT_READY(HttpStatus.CONFLICT),
    PROMOTION_INCOMPLETE(HttpStatus.CONFLICT),
    NEXT_YEAR_MISSING(HttpStatus.UNPROCESSABLE_CONTENT),
    YEAR_CLOSED(HttpStatus.CONFLICT),
    // A.10 Results (Sprint 5: publishing, comments)
    RESULTS_NOT_CALCULATED(HttpStatus.CONFLICT),
    RESULTS_ALREADY_PUBLISHED(HttpStatus.CONFLICT),
    RESULT_NOT_PUBLISHED(HttpStatus.NOT_FOUND),
    COMMENT_LOCKED(HttpStatus.CONFLICT),
    PDF_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),

    // A.12 Files, imports and jobs (Sprint 2)
    FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    UNSUPPORTED_FILE_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    FILE_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT),
    IMPORT_TEMPLATE_INVALID(HttpStatus.UNPROCESSABLE_CONTENT),
    IMPORT_ROW_ERRORS(HttpStatus.UNPROCESSABLE_CONTENT),
    /** Only stored in a job's status, never sent as an HTTP error. */
    JOB_FAILED(HttpStatus.INTERNAL_SERVER_ERROR),
    FILE_LINK_EXPIRED(HttpStatus.GONE),

    // A.13 Telegram (Sprint 6)
    TELEGRAM_ALREADY_LINKED(HttpStatus.CONFLICT),
    TELEGRAM_NOT_LINKED(HttpStatus.CONFLICT),

    // A.14 Reports (Sprint 7: export, S7-T08)
    REPORT_TOO_LARGE_FOR_PDF(HttpStatus.UNPROCESSABLE_CONTENT);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    /**
     * 이 코드의 HTTP 상태.
     * HTTP status of this code.
     *
     * @return the HTTP status
     */
    // req: API §2.3
    public HttpStatus status() {
        return status;
    }

    /**
     * 메시지 파일의 키.
     * Message key of this code.
     *
     * @return {@code error.<CODE>}
     */
    // req: ERR-02
    public String messageKey() {
        return "error." + name();
    }

    /**
     * RFC 9457 {@code type} 경로 (케밥 표기).
     * Kebab-case slug used in the RFC 9457 {@code type} URI.
     *
     * @return e.g. {@code not-found}
     */
    // req: API §2.3
    public String slug() {
        return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
