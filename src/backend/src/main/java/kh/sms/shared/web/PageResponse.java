package kh.sms.shared.web;

import java.util.List;

/**
 * 목록 응답 {@code {items, page}}.
 * List response {@code {items, page}} (API §2.2).
 *
 * @param items rows of this page
 * @param page  paging information
 * @param <T>   row type
 */
// req: API §2.2, §5
public record PageResponse<T>(List<T> items, Page page) {

    /**
     * 페이지 정보.
     * Paging information.
     *
     * @param limit      page size
     * @param nextCursor cursor of the next page, {@code null} on the last page
     * @param hasMore    whether more rows exist
     */
    public record Page(int limit, String nextCursor, boolean hasMore) {
    }
}
