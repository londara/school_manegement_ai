package kh.sms.shared.logging;

/**
 * 개인정보 마스킹 도우미 (로그·목록 표시용).
 * Personal-data masking helpers for logs and list views.
 *
 * <p>Logging rule (ADR-004 §2.2 #6): log lines may contain only IDs, codes and the request ID.
 * Names, phone numbers, dates of birth and sensitive fields are never logged; when a value must be
 * shown partly (e.g. a phone in a list), use these helpers.
 */
// req: NFR-SEC-LOG, NFR-SEC-PII, API SEC-07 — ADR-004
public final class PiiMask {

    private static final String STARS = "***";

    private PiiMask() {
    }

    /**
     * 전화번호를 앞 3자리·뒤 3자리만 보이게 가린다 ({@code 012 *** 678}).
     * Masks a phone number, keeping the first and last three digits ({@code 012 *** 678}).
     *
     * @param phone phone number in any format, may be {@code null}
     * @return the masked number, or {@code null} for {@code null}
     */
    // req: API SEC-07
    public static String maskPhone(String phone) {
        if (phone == null) {
            return null;
        }
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() <= 6) {
            return STARS;
        }
        return digits.substring(0, 3) + " " + STARS + " " + digits.substring(digits.length() - 3);
    }

    /**
     * 이메일을 첫 글자와 도메인만 보이게 가린다 ({@code s***@example.org}).
     * Masks an e-mail address, keeping the first letter and the domain ({@code s***@example.org}).
     *
     * @param email address, may be {@code null}
     * @return the masked address, or {@code null} for {@code null}
     */
    // req: API SEC-07
    public static String maskEmail(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        if (at < 1) {
            return STARS;
        }
        return email.charAt(0) + STARS + email.substring(at);
    }

    /**
     * 값을 완전히 가린다 (예: 민감 정보).
     * Hides a value completely (e.g. a sensitive field).
     *
     * @param value any value
     * @return {@code [hidden]} unless the value is {@code null}
     */
    // req: NFR-SEC-PII (class S data never shown in logs)
    public static String hide(Object value) {
        return value == null ? null : "[hidden]";
    }
}
