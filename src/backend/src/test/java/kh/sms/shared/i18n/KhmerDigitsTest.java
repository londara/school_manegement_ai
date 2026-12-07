package kh.sms.shared.i18n;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * 크메르 숫자 변환 테스트.
 * Tests for Khmer digit conversion.
 */
// req: NFR-USE-05, AMB-008
class KhmerDigitsTest {

    @Test
    void convertsWesternToKhmerDigits() {
        assertThat(KhmerDigits.toKhmer("0123456789")).isEqualTo("០១២៣៤៥៦៧៨៩");
        assertThat(KhmerDigits.toKhmer("Grade 12, rank 3 / 45")).isEqualTo("Grade ១២, rank ៣ / ៤៥");
    }

    @Test
    void convertsKhmerToWesternDigitsForInput() {
        assertThat(KhmerDigits.toWestern("០១២ ៣៤៥ ៦៧៨")).isEqualTo("012 345 678");
        assertThat(KhmerDigits.toWestern("8.5 និង ៩")).isEqualTo("8.5 និង 9");
    }

    @Test
    void roundTripKeepsText() {
        String text = "ពិន្ទុ 42.5 / 50";
        assertThat(KhmerDigits.toWestern(KhmerDigits.toKhmer(text))).isEqualTo(text);
    }

    @Test
    void nullStaysNull() {
        assertThat(KhmerDigits.toKhmer(null)).isNull();
        assertThat(KhmerDigits.toWestern(null)).isNull();
    }

    @Test
    void formatsNumbersByLanguage() {
        assertThat(KhmerDigits.format(30, KhmerDigits.KHMER)).isEqualTo("៣០");
        assertThat(KhmerDigits.format(new BigDecimal("8.5"), KhmerDigits.KHMER)).isEqualTo("៨.៥");
        assertThat(KhmerDigits.format(30, Locale.ENGLISH)).isEqualTo("30");
    }

    @Test
    void detectsKhmerLocale() {
        assertThat(KhmerDigits.isKhmer(Locale.forLanguageTag("km-KH"))).isTrue();
        assertThat(KhmerDigits.isKhmer(Locale.ENGLISH)).isFalse();
        assertThat(KhmerDigits.isKhmer(null)).isFalse();
    }
}
