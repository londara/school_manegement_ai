package kh.sms.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Bean Validation → 필드 오류 코드 변환 테스트.
 * Tests mapping Bean Validation constraints to field error codes.
 */
// req: API Appendix A.14
class ValidationMappingTest {

    @Test
    void requiredConstraints() {
        for (String c : new String[] {"NotNull", "NotBlank", "NotEmpty"}) {
            assertThat(ValidationMapping.toViolation("username", c, null, List.of()).code())
                    .isEqualTo(FieldErrorCode.REQUIRED);
        }
    }

    @Test
    void sizeTooShortCarriesMin() {
        // Spring passes @Size arguments sorted by name: max, min
        FieldViolation v = ValidationMapping.toViolation("password", "Size", "abc", List.of(100, 8));
        assertThat(v.code()).isEqualTo(FieldErrorCode.TOO_SHORT);
        assertThat(v.args()).containsEntry("min", 8);
    }

    @Test
    void sizeTooLongCarriesMax() {
        FieldViolation v = ValidationMapping.toViolation("code", "Size", "x".repeat(30), List.of(20, 1));
        assertThat(v.code()).isEqualTo(FieldErrorCode.TOO_LONG);
        assertThat(v.args()).containsEntry("max", 20);
    }

    @Test
    void sizeOnCollection() {
        FieldViolation v = ValidationMapping.toViolation("items", "Size", List.of(), List.of(10, 1));
        assertThat(v.code()).isEqualTo(FieldErrorCode.TOO_SHORT);
    }

    @Test
    void minAndMaxNormalizeWholeNumbers() {
        FieldViolation min = ValidationMapping.toViolation("score", "DecimalMin", "-1",
                List.of(new BigDecimal("0.00")));
        assertThat(min.code()).isEqualTo(FieldErrorCode.MIN_VALUE);
        assertThat(min.args()).containsEntry("min", 0L);

        FieldViolation max = ValidationMapping.toViolation("score", "Max", 51, List.of(50L));
        assertThat(max.code()).isEqualTo(FieldErrorCode.MAX_EXCEEDED);
        assertThat(max.args()).containsEntry("max", 50L);

        FieldViolation decimal = ValidationMapping.toViolation("score", "DecimalMax", 99, List.of(new BigDecimal("42.5")));
        assertThat(decimal.args()).containsEntry("max", new BigDecimal("42.5"));
    }

    @Test
    void otherConstraints() {
        assertThat(ValidationMapping.toViolation("f", "Pattern", "x", List.of()).code())
                .isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(ValidationMapping.toViolation("f", "Email", "x", List.of()).code())
                .isEqualTo(FieldErrorCode.INVALID_EMAIL);
        assertThat(ValidationMapping.toViolation("f", "PastOrPresent", "x", List.of()).code())
                .isEqualTo(FieldErrorCode.DATE_IN_FUTURE);
        assertThat(ValidationMapping.toViolation("f", "typeMismatch", "x", List.of()).code())
                .isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(ValidationMapping.toViolation("f", "Something", "x", List.of()).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(ValidationMapping.toViolation("f", null, "x", List.of()).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
    }
}
