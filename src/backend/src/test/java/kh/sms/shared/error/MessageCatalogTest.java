package kh.sms.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 오류 카탈로그 완전성 테스트: 모든 코드가 크메르어·영어 문구를 가진다.
 * Catalog completeness: every code has a Khmer and an English text, and both files have the same keys.
 */
// req: API Appendix A ERR-02, ERR-08, NFR-USE-01/05
class MessageCatalogTest {

    private static final Pattern WESTERN_DIGIT = Pattern.compile("[0-9]");

    private static Properties load(String name) throws IOException {
        Properties p = new Properties();
        try (InputStream in = MessageCatalogTest.class.getResourceAsStream("/i18n/" + name)) {
            assertThat(in).as(name).isNotNull();
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    @Test
    void everyErrorCodeHasKhmerAndEnglishText() throws IOException {
        Properties km = load("messages_km.properties");
        Properties en = load("messages_en.properties");
        for (ErrorCode code : ErrorCode.values()) {
            assertThat(km.getProperty(code.messageKey())).as("km " + code).isNotBlank();
            assertThat(en.getProperty(code.messageKey())).as("en " + code).isNotBlank();
        }
        for (FieldErrorCode code : FieldErrorCode.values()) {
            assertThat(km.getProperty(code.messageKey())).as("km " + code).isNotBlank();
            assertThat(en.getProperty(code.messageKey())).as("en " + code).isNotBlank();
        }
    }

    @Test
    void khmerAndEnglishFilesHaveTheSameKeys() throws IOException {
        assertThat(load("messages_km.properties").stringPropertyNames())
                .containsExactlyInAnyOrderElementsOf(load("messages_en.properties").stringPropertyNames());
    }

    @Test
    void khmerTextsUseKhmerDigitsOnly() throws IOException {
        Properties km = load("messages_km.properties");
        for (String key : km.stringPropertyNames()) {
            String withoutPlaceholders = km.getProperty(key).replaceAll("\\{[A-Za-z0-9_]+}", "");
            assertThat(WESTERN_DIGIT.matcher(withoutPlaceholders).find()).as("Western digit in km " + key).isFalse();
        }
    }

    @Test
    void textsHaveNoInternalDetails() throws IOException {
        for (String file : new String[] {"messages_km.properties", "messages_en.properties"}) {
            Properties p = load(file);
            for (String key : p.stringPropertyNames()) {
                assertThat(p.getProperty(key)).as(file + " " + key)
                        .doesNotContain("Exception", "SQL", "java.", "null");
            }
        }
    }

    @Test
    void slugAndStatusAreConsistent() {
        assertThat(ErrorCode.NOT_FOUND.slug()).isEqualTo("not-found");
        assertThat(ErrorCode.NOT_FOUND.status().value()).isEqualTo(404);
        assertThat(ErrorCode.VALIDATION_FAILED.status().value()).isEqualTo(422);
        assertThat(ErrorCode.ACCOUNT_LOCKED.status().value()).isEqualTo(423);
        assertThat(FieldErrorCode.REQUIRED.messageKey()).isEqualTo("fielderror.REQUIRED");
    }
}
