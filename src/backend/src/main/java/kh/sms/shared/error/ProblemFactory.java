package kh.sms.shared.error;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import kh.sms.shared.config.AppProperties;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.web.RequestIds;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

/**
 * 오류 코드로 RFC 9457 Problem Details 본문을 만든다.
 * Builds RFC 9457 Problem Details bodies from catalog error codes.
 *
 * <p>Body fields: {@code type}, {@code title}, {@code status}, {@code detail}, {@code instance},
 * plus {@code code}, {@code requestId} and, for field problems, {@code errors[]} (API §2.3).
 * Never contains stack traces, SQL or class names.
 */
// req: API §2.3, Appendix A ERR-01, ERR-05, ERR-07, ERR-09
@Component
public class ProblemFactory {

    private final MessageResolver messages;
    private final String typeBase;

    /**
     * 생성자.
     * Creates the factory.
     *
     * @param messages   message resolver
     * @param properties application settings (error {@code type} base URI)
     */
    public ProblemFactory(MessageResolver messages, AppProperties properties) {
        this.messages = messages;
        String base = properties.errors().typeBase();
        this.typeBase = base.endsWith("/") ? base : base + "/";
    }

    /**
     * 오류 코드와 값으로 Problem Details 를 만든다.
     * Creates the problem details for a code.
     *
     * @param code       catalog error code
     * @param args       placeholder values
     * @param violations field problems (may be empty)
     * @param path       request path, used as {@code instance}
     * @param locale     reader's language
     * @return the problem details
     */
    // req: API §2.3, ERR-01, ERR-05
    public ProblemDetail create(ErrorCode code, Map<String, ?> args, List<FieldViolation> violations,
            String path, Locale locale) {
        Map<String, Object> values = new HashMap<>(args == null ? Map.of() : args);
        String requestId = RequestIds.current();
        values.putIfAbsent("requestId", requestId);

        String text = messages.resolve(code.messageKey(), values, locale);
        ProblemDetail problem = ProblemDetail.forStatus(code.status());
        problem.setType(URI.create(typeBase + code.slug()));
        problem.setTitle(text);
        problem.setDetail(text);
        if (path != null) {
            problem.setInstance(URI.create(path));
        }
        problem.setProperty("code", code.name());
        problem.setProperty("requestId", requestId);
        if (violations != null && !violations.isEmpty()) {
            problem.setProperty("errors", renderViolations(violations, locale));
        }
        return problem;
    }

    private List<Map<String, Object>> renderViolations(List<FieldViolation> violations, Locale locale) {
        List<Map<String, Object>> out = new ArrayList<>(violations.size());
        for (FieldViolation v : violations) {
            Map<String, Object> values = new HashMap<>(v.args());
            values.put("field", fieldLabel(v.field(), locale));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("field", v.field());
            item.put("code", v.code().name());
            item.put("message", messages.resolve(v.code().messageKey(), values, locale));
            out.add(item);
        }
        return out;
    }

    /**
     * 필드 경로의 마지막 이름으로 사용자용 라벨을 찾는다 ({@code field.<name>}).
     * Finds the user-facing label for a field path from {@code field.<name>}.
     */
    private String fieldLabel(String fieldPath, Locale locale) {
        String name = fieldPath;
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            name = name.substring(dot + 1);
        }
        int bracket = name.indexOf('[');
        if (bracket >= 0) {
            name = name.substring(0, bracket);
        }
        return messages.resolveOrDefault("field." + name, name, locale);
    }
}
