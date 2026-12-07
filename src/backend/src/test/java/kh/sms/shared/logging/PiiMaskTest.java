package kh.sms.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 개인정보 마스킹 테스트.
 * Tests for personal-data masking.
 */
// req: API SEC-07, NFR-SEC-LOG
class PiiMaskTest {

    @Test
    void masksPhoneKeepingFirstAndLastThreeDigits() {
        assertThat(PiiMask.maskPhone("012345678")).isEqualTo("012 *** 678");
        assertThat(PiiMask.maskPhone("012 345 678")).isEqualTo("012 *** 678");
        assertThat(PiiMask.maskPhone("+855 12 345 678")).isEqualTo("855 *** 678");
    }

    @Test
    void shortOrMissingPhones() {
        assertThat(PiiMask.maskPhone("12345")).isEqualTo("***");
        assertThat(PiiMask.maskPhone(null)).isNull();
    }

    @Test
    void hidesSensitiveValues() {
        assertThat(PiiMask.hide("ID Poor 1")).isEqualTo("[hidden]");
        assertThat(PiiMask.hide(null)).isNull();
    }
}
