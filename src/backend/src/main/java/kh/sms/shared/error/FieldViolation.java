package kh.sms.shared.error;

import java.util.Map;
import java.util.Objects;

/**
 * 한 입력 필드의 검증 실패.
 * One failed field check.
 *
 * @param field path of the field, e.g. {@code guardians[0].phone}
 * @param code  field error code
 * @param args  extra placeholder values (e.g. {@code min}, {@code max})
 */
// req: API Appendix A.14, ERR-05
public record FieldViolation(String field, FieldErrorCode code, Map<String, Object> args) {

    /**
     * 값 검증과 불변 복사.
     * Validates and copies the values.
     */
    public FieldViolation {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(code, "code");
        args = args == null ? Map.of() : Map.copyOf(args);
    }

    /**
     * 추가 값 없는 검증 실패를 만든다.
     * Creates a violation without extra values.
     *
     * @param field field path
     * @param code  field error code
     * @return the violation
     */
    // req: A.14
    public static FieldViolation of(String field, FieldErrorCode code) {
        return new FieldViolation(field, code, Map.of());
    }
}
