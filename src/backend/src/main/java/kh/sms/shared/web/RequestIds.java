package kh.sms.shared.web;

import org.slf4j.MDC;

/**
 * 현재 요청 ID 조회 도우미.
 * Helper to read the current request ID.
 */
// req: API §2 (X-Request-Id), ERR-07, NFR-OPS-MON
public final class RequestIds {

    /** HTTP header carrying the request ID. */
    public static final String HEADER = "X-Request-Id";

    /** MDC key of the request ID (appears in every log line). */
    public static final String MDC_KEY = "requestId";

    private RequestIds() {
    }

    /**
     * 현재 스레드의 요청 ID.
     * Request ID of the current thread.
     *
     * @return the request ID, or {@code "-"} outside a request
     */
    // req: ERR-07
    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id == null ? "-" : id;
    }
}
