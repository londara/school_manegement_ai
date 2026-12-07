package kh.sms.shared.i18n;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.MessageSource;
import org.springframework.context.NoSuchMessageException;
import org.springframework.stereotype.Component;

/**
 * 메시지 파일에서 문구를 찾고 {이름} 자리표시자를 채운다.
 * Looks up texts in the message files and fills named {@code {placeholders}}.
 *
 * <p>Message texts live only in {@code messages_km.properties} / {@code messages_en.properties} (ERR-02).
 * Numbers filled into Khmer texts are shown with Khmer digits (ERR-08); other values are inserted as is.
 */
// req: API Appendix A ERR-01..03, ERR-08, NFR-USE-01/05
@Component
public class MessageResolver {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z][A-Za-z0-9_]*)}");

    private final MessageSource messageSource;

    /**
     * 생성자.
     * Creates the resolver.
     *
     * @param messageSource Spring message source backed by {@code i18n/messages*.properties}
     */
    public MessageResolver(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    /**
     * 키의 문구를 찾아 자리표시자를 채운다.
     * Resolves a message key and fills its placeholders.
     *
     * @param key    message key, e.g. {@code error.NOT_FOUND}
     * @param args   placeholder values by name (may be empty)
     * @param locale reader's language
     * @return the finished text
     * @throws NoSuchMessageException when the key is missing
     */
    // req: ERR-01, ERR-02, ERR-08
    public String resolve(String key, Map<String, ?> args, Locale locale) {
        String template = messageSource.getMessage(key, null, locale);
        if (args != null && args.values().stream().anyMatch(MessageKey.class::isInstance)) {
            java.util.Map<String, Object> translated = new java.util.HashMap<>(args);
            translated.replaceAll((name, value) -> value instanceof MessageKey mk
                    ? messageSource.getMessage(mk.key(), null, mk.key(), locale) : value);
            return fill(template, translated, locale);
        }
        return fill(template, args, locale);
    }

    /**
     * 키가 없으면 기본 문구를 쓴다.
     * Resolves a key, falling back to a default text when the key is missing.
     *
     * @param key          message key
     * @param defaultText  text used when the key is missing
     * @param locale       reader's language
     * @return the text
     */
    // req: ERR-05 (field labels)
    public String resolveOrDefault(String key, String defaultText, Locale locale) {
        return messageSource.getMessage(key, null, defaultText, locale);
    }

    /**
     * 템플릿의 {이름} 자리표시자를 값으로 바꾼다.
     * Replaces {@code {name}} placeholders in a template; unknown names are left unchanged.
     *
     * @param template text with placeholders
     * @param args     values by name
     * @param locale   reader's language (numbers become Khmer digits for Khmer)
     * @return the filled text
     */
    // req: ERR-03, ERR-08
    static String fill(String template, Map<String, ?> args, Locale locale) {
        if (args == null || args.isEmpty()) {
            return template;
        }
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            Object value = args.get(name);
            String replacement;
            if (value == null) {
                replacement = m.group();
            } else if (value instanceof Number number) {
                replacement = KhmerDigits.format(number, locale);
            } else {
                replacement = String.valueOf(value);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }
}
