package kh.sms.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 요청 ID 필터 테스트.
 * Tests for the request ID filter.
 */
// req: API §2 (X-Request-Id), ERR-07, TM-008
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    void keepsSafeClientId() {
        assertThat(RequestIdFilter.pickId("c0a8012e-7f3b-4d1e")).isEqualTo("c0a8012e-7f3b-4d1e");
    }

    @Test
    void replacesUnsafeOrMissingId() {
        assertThat(RequestIdFilter.pickId(null)).hasSize(36);
        assertThat(RequestIdFilter.pickId("short")).hasSize(36);
        assertThat(RequestIdFilter.pickId("bad\nlog injection value")).hasSize(36);
        assertThat(RequestIdFilter.pickId("x".repeat(65))).hasSize(36);
    }

    @Test
    void putsIdInMdcDuringRequestAndHeaderOnResponse() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/ping");
        request.addHeader(RequestIds.HEADER, "client-id-0001");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seen = new AtomicReference<>();
        FilterChain chain = (req, res) -> seen.set(RequestIds.current());

        filter.doFilter(request, response, chain);

        assertThat(seen.get()).isEqualTo("client-id-0001");
        assertThat(response.getHeader(RequestIds.HEADER)).isEqualTo("client-id-0001");
        assertThat(MDC.get(RequestIds.MDC_KEY)).isNull();
        assertThat(RequestIds.current()).isEqualTo("-");
    }
}
