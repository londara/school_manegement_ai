package kh.sms.shared.error;

/**
 * 입력 필드 검증 오류 코드 ({@code errors[]} 안에서 사용).
 * Field validation codes used inside {@code errors[]} (API Appendix A.14).
 *
 * <p>Text key: {@code fielderror.<CODE>}; {@code {field}} is filled with the field label
 * from {@code field.<name>}.
 */
// req: API Appendix A.14, ERR-05
public enum FieldErrorCode {
    REQUIRED,
    TOO_SHORT,
    TOO_LONG,
    INVALID_FORMAT,
    INVALID_VALUE,
    MIN_VALUE,
    MAX_EXCEEDED,
    INVALID_DATE,
    DATE_IN_FUTURE,
    INVALID_PHONE,
    INVALID_EMAIL,
    UNKNOWN_FIELD;

    /**
     * 메시지 파일의 키.
     * Message key of this code.
     *
     * @return {@code fielderror.<CODE>}
     */
    // req: ERR-02
    public String messageKey() {
        return "fielderror." + name();
    }
}
