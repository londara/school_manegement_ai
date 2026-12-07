package kh.sms.shared.web;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.function.ToLongFunction;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;

/**
 * 키셋 페이지 커서 (마지막 ID, 불투명 문자열). OFFSET 은 쓰지 않는다.
 * Keyset pagination cursor: the last seen ID as an opaque string. OFFSET paging is never used (API §5).
 */
// req: API §5, NFR-SCALE-04
public final class Cursor {

    /** Default page size. */
    public static final int DEFAULT_LIMIT = 50;
    /** Maximum page size. */
    public static final int MAX_LIMIT = 200;

    private Cursor() {
    }

    /**
     * 커서를 마지막 ID로 푼다.
     * Decodes a cursor into the last seen ID.
     *
     * @param cursor opaque cursor or {@code null}
     * @return the last ID, or 0 for the first page
     */
    // req: API §5
    public static long decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0L;
        }
        try {
            String text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            return Long.parseLong(text.substring(text.indexOf(':') + 1));
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    /**
     * 마지막 ID를 커서로 만든다.
     * Encodes the last ID as a cursor.
     *
     * @param lastId last ID of the page
     * @return opaque cursor
     */
    public static String encode(long lastId) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("id:" + lastId).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 페이지 크기 검사 (기본 50, 최대 200).
     * Validates the page size (default 50, max 200).
     *
     * @param limit requested size or {@code null}
     * @return the size to use
     */
    public static int limit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return limit;
    }

    /**
     * limit+1 개를 읽은 결과로 페이지를 만든다.
     * Builds a page from rows read with {@code limit + 1}.
     *
     * @param rows  rows (up to limit + 1)
     * @param limit page size
     * @param idOf  ID of a row
     * @param <T>   row type
     * @return the page
     */
    // req: API §2.2 list response
    public static <T> PageResponse<T> page(List<T> rows, int limit, ToLongFunction<T> idOf) {
        boolean hasMore = rows.size() > limit;
        List<T> items = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? encode(idOf.applyAsLong(items.get(items.size() - 1))) : null;
        return new PageResponse<>(List.copyOf(items), new PageResponse.Page(limit, next, hasMore));
    }
}
