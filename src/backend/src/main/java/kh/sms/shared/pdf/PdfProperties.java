package kh.sms.shared.pdf;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * PDF 생성 설정 (ADR-009).
 * PDF settings: headless Chromium started as a command by the worker (ADR-009). Without {@code chromiumPath}
 * PDF jobs fail with {@code PDF_UNAVAILABLE}; the screen version of the report book still works.
 *
 * @param chromiumPath  path of {@code chrome-headless-shell} (worker image; Playwright's copy on a developer PC)
 *                      — {@code APP_PDF_CHROMIUM_PATH}
 * @param timeout       longest one render may take; the process is killed after it and the job retries
 * @param maxConcurrent renders at once per process (each uses about one CPU core)
 * @param noSandbox     start Chromium with {@code --no-sandbox} (only where the container cannot give it its own
 *                      sandbox; the page is our own escaped HTML without scripts)
 */
// req: ADR-009, FR-RES-004, S5-T06
@ConfigurationProperties("app.pdf")
public record PdfProperties(
        String chromiumPath,
        @DefaultValue("60s") Duration timeout,
        @DefaultValue("2") int maxConcurrent,
        @DefaultValue("false") boolean noSandbox) {
}
