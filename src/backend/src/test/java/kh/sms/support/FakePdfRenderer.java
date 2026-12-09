package kh.sms.support;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kh.sms.shared.pdf.PdfRenderer;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 테스트용 PDF 생성기 (Chromium 없이).
 * PDF renderer for the test profile: no Chromium needed. Returns a small "PDF" that names the number of report
 * book pages, and keeps the last HTML so tests can check what would be printed. The real renderer has its own
 * test ({@code ChromiumPdfRendererTest}, runs when a Chromium binary is configured).
 */
// req: S5-T06, ADR-009
@Component
@Primary
@Profile("test")
public class FakePdfRenderer implements PdfRenderer {

    /** The last page rendered. */
    public static final AtomicReference<String> LAST_HTML = new AtomicReference<>();
    /** Renders so far. */
    public static final AtomicInteger RENDERS = new AtomicInteger();

    @Override
    public byte[] render(String html) {
        LAST_HTML.set(html);
        RENDERS.incrementAndGet();
        int pages = html.split("<section class=\"book\">", -1).length - 1;
        return ("%PDF-fake pages=" + pages).getBytes(StandardCharsets.US_ASCII);
    }
}
