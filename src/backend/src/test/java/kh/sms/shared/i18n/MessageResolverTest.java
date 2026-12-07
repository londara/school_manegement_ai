package kh.sms.shared.i18n;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 자리표시자 채우기 테스트.
 * Tests for filling named placeholders.
 */
// req: ERR-01, ERR-03, ERR-08
class MessageResolverTest {

    @Test
    void fillsNamedPlaceholders() {
        String out = MessageResolver.fill("Wait {seconds} seconds, code {requestId}.",
                Map.of("seconds", 30, "requestId", "abc-123"), Locale.ENGLISH);
        assertThat(out).isEqualTo("Wait 30 seconds, code abc-123.");
    }

    @Test
    void numbersBecomeKhmerDigitsInKhmerButTextStaysAsIs() {
        String out = MessageResolver.fill("រង់ចាំ {seconds} វិនាទី {requestId}",
                Map.of("seconds", 30, "requestId", "req-0042"), KhmerDigits.KHMER);
        assertThat(out).isEqualTo("រង់ចាំ ៣០ វិនាទី req-0042");
    }

    @Test
    void unknownPlaceholdersAreLeftUnchanged() {
        assertThat(MessageResolver.fill("Hello {name}", Map.of("other", 1), Locale.ENGLISH))
                .isEqualTo("Hello {name}");
    }

    @Test
    void noArgumentsReturnsTemplate() {
        assertThat(MessageResolver.fill("Plain {x}", Map.of(), Locale.ENGLISH)).isEqualTo("Plain {x}");
        assertThat(MessageResolver.fill("Plain", null, Locale.ENGLISH)).isEqualTo("Plain");
    }

    @Test
    void valuesWithDollarAndBackslashAreSafe() {
        assertThat(MessageResolver.fill("Value {v}", Map.of("v", "a$1\\b"), Locale.ENGLISH))
                .isEqualTo("Value a$1\\b");
    }
}
