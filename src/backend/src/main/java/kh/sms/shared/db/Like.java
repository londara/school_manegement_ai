package kh.sms.shared.db;

import java.util.Locale;

/**
 * 사용자 검색어를 {@code LIKE} 패턴으로 안전하게 바꾼다.
 * Turns user search text into a {@code LIKE} pattern that matches the text literally.
 *
 * <p>{@code %} and {@code _} in the text are wildcards to the database: a search for "a_b" also found "axb"
 * (review NT-03). They are escaped with a backslash, the default {@code LIKE} escape character of both
 * PostgreSQL and H2, so the queries need no {@code ESCAPE} clause.
 */
// req: NT-03
public final class Like {

    private Like() {
    }

    /**
     * "포함" 패턴: {@code %text%}.
     * A "contains" pattern for the text, with its wildcards escaped.
     *
     * @param text search text, not {@code null}
     * @return {@code %text%}, escaped
     */
    public static String contains(String text) {
        return "%" + escape(text) + "%";
    }

    /**
     * 소문자 "포함" 패턴 ({@code lower(column) like ?} 용).
     * A lower-case "contains" pattern, for {@code lower(column) like ?}.
     *
     * @param text search text, not {@code null}
     * @return {@code %text%} in lower case, escaped
     */
    public static String containsLower(String text) {
        return contains(text.toLowerCase(Locale.ROOT));
    }

    /**
     * 와일드카드와 이스케이프 문자를 이스케이프한다.
     * Escapes the backslash, {@code %} and {@code _}.
     *
     * @param text text
     * @return the text, matched literally by {@code LIKE}
     */
    public static String escape(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
