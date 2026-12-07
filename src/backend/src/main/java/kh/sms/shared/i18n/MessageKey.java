package kh.sms.shared.i18n;

/**
 * 자리표시자 값으로 쓰는 메시지 키 — 독자의 언어로 번역되어 들어간다.
 * A message key used as a placeholder value; it is translated into the reader's language before filling
 * (e.g. {@code {scopeType}} → "school" / "សាលា").
 *
 * @param key message key, e.g. {@code scope.SCHOOL}
 */
// req: ERR-01, NFR-USE-01
public record MessageKey(String key) {
}
