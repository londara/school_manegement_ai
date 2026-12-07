package kh.sms.shared.error;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bean Validation 제약을 필드 오류 코드로 바꾼다.
 * Maps Bean Validation constraint names to catalog field error codes (A.14).
 */
// req: API Appendix A.14, ERR-05
final class ValidationMapping {

    private ValidationMapping() {
    }

    /**
     * 한 필드 오류를 변환한다.
     * Converts one field error.
     *
     * @param field         field path
     * @param constraint    constraint name, e.g. {@code NotBlank}, {@code Size}
     * @param rejectedValue the value that failed
     * @param numbers       numeric annotation arguments in attribute-name order
     *                      (for {@code @Size}: max, min)
     * @return the violation
     */
    // req: A.14
    static FieldViolation toViolation(String field, String constraint, Object rejectedValue, List<Number> numbers) {
        String name = constraint == null ? "" : constraint;
        Map<String, Object> args = new HashMap<>();
        FieldErrorCode code = switch (name) {
            case "NotNull", "NotBlank", "NotEmpty" -> FieldErrorCode.REQUIRED;
            case "Size", "Length" -> sizeCode(rejectedValue, numbers, args);
            case "Min", "DecimalMin", "Positive", "PositiveOrZero" -> {
                putLast(numbers, "min", args);
                yield FieldErrorCode.MIN_VALUE;
            }
            case "Max", "DecimalMax", "Negative", "NegativeOrZero" -> {
                putLast(numbers, "max", args);
                yield FieldErrorCode.MAX_EXCEEDED;
            }
            case "Pattern" -> FieldErrorCode.INVALID_FORMAT;
            case "Email" -> FieldErrorCode.INVALID_EMAIL;
            case "Past", "PastOrPresent" -> FieldErrorCode.DATE_IN_FUTURE;
            case "typeMismatch" -> FieldErrorCode.INVALID_FORMAT;
            default -> FieldErrorCode.INVALID_VALUE;
        };
        return new FieldViolation(field, code, args);
    }

    /**
     * {@code @Size}: 값 길이가 최소보다 짧으면 TOO_SHORT, 아니면 TOO_LONG.
     * For {@code @Size}: TOO_SHORT when shorter than the minimum, otherwise TOO_LONG.
     */
    private static FieldErrorCode sizeCode(Object value, List<Number> numbers, Map<String, Object> args) {
        // Spring sorts annotation attributes by name: max, min.
        Number max = numbers.size() >= 1 ? numbers.get(0) : null;
        Number min = numbers.size() >= 2 ? numbers.get(1) : null;
        int length = lengthOf(value);
        if (min != null && length < min.intValue()) {
            args.put("min", min.intValue());
            return FieldErrorCode.TOO_SHORT;
        }
        if (max != null) {
            args.put("max", max.intValue());
        }
        return FieldErrorCode.TOO_LONG;
    }

    private static int lengthOf(Object value) {
        if (value instanceof CharSequence s) {
            return s.length();
        }
        if (value instanceof java.util.Collection<?> c) {
            return c.size();
        }
        return 0;
    }

    private static void putLast(List<Number> numbers, String key, Map<String, Object> args) {
        if (!numbers.isEmpty()) {
            args.put(key, normalize(numbers.get(numbers.size() - 1)));
        }
    }

    /**
     * 정수 값은 소수점 없이 보이게 한다 (예: 50.00 → 50).
     * Shows whole numbers without decimals (e.g. 50.00 → 50).
     */
    private static Number normalize(Number n) {
        java.math.BigDecimal d = new java.math.BigDecimal(n.toString()).stripTrailingZeros();
        return d.scale() <= 0 ? d.longValue() : d;
    }
}
