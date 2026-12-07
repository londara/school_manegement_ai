package kh.sms.shared.i18n;

import java.util.Locale;

/**
 * 서양 숫자(0–9)와 크메르 숫자(០–៩) 변환.
 * Converts between Western digits (0–9) and Khmer digits (០–៩).
 *
 * <p>Khmer screens, report books, Telegram and error messages show numbers with Khmer digits;
 * English uses 0–9; input accepts both. The API and database always store plain numbers —
 * conversion happens only when text is shown (NFR-USE-05, AMB-008).
 */
// req: NFR-USE-05, API Appendix A ERR-08
public final class KhmerDigits {

    /** Unicode code point of KHMER DIGIT ZERO (U+17E0). */
    private static final char KHMER_ZERO = '០';

    /** Khmer language locale. */
    public static final Locale KHMER = Locale.forLanguageTag("km");

    private KhmerDigits() {
    }

    /**
     * 서양 숫자를 크메르 숫자로 바꾼다.
     * Replaces every Western digit with the matching Khmer digit.
     *
     * @param text text to convert, may be {@code null}
     * @return converted text, or {@code null} when the input is {@code null}
     */
    // req: NFR-USE-05
    public static String toKhmer(String text) {
        if (text == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(c >= '0' && c <= '9' ? (char) (KHMER_ZERO + (c - '0')) : c);
        }
        return out.toString();
    }

    /**
     * 크메르 숫자를 서양 숫자로 바꾼다 (입력 정규화).
     * Replaces every Khmer digit with the matching Western digit (input normalization).
     *
     * @param text text to convert, may be {@code null}
     * @return converted text, or {@code null} when the input is {@code null}
     */
    // req: NFR-USE-05 (input accepts both ០–៩ and 0–9)
    public static String toWestern(String text) {
        if (text == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(c >= KHMER_ZERO && c <= KHMER_ZERO + 9 ? (char) ('0' + (c - KHMER_ZERO)) : c);
        }
        return out.toString();
    }

    /**
     * 언어에 맞게 숫자를 표시한다: 크메르어면 ០–៩, 그 외는 0–9.
     * Formats a number for display: Khmer digits for Khmer, Western digits otherwise.
     *
     * @param number number to show
     * @param locale language of the reader
     * @return the number as display text
     */
    // req: NFR-USE-05
    public static String format(Number number, Locale locale) {
        String plain = String.valueOf(number);
        return isKhmer(locale) ? toKhmer(plain) : plain;
    }

    /**
     * 크메르어 로케일인지 확인한다.
     * Tells whether the locale is Khmer.
     *
     * @param locale locale to check, may be {@code null}
     * @return {@code true} for Khmer
     */
    // req: NFR-USE-01
    public static boolean isKhmer(Locale locale) {
        return locale != null && KHMER.getLanguage().equals(locale.getLanguage());
    }
}
