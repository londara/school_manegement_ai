package kh.sms.shared.pdf;

/**
 * HTML 페이지를 A4 PDF 로 만드는 렌더러.
 * HTML → PDF.
 * Turns a complete HTML page (server-made, every value escaped, no scripts, no outside links) into an A4 PDF.
 */
// req: ADR-009, S5-T06
public interface PdfRenderer {

    /**
     * HTML 을 PDF 로.
     * Renders the page.
     *
     * @param html complete HTML document
     * @return the PDF bytes
     * @throws kh.sms.shared.error.ApiException {@code PDF_UNAVAILABLE} when no renderer is configured
     */
    byte[] render(String html);
}
