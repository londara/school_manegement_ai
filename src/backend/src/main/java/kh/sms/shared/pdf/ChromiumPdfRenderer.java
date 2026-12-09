package kh.sms.shared.pdf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 헤드리스 Chromium 으로 PDF 생성 (명령 실행, ADR-009).
 * Renders PDFs with headless Chromium started as a command, one process per render (a whole class is one page
 * set, so one start). Each render gets its own temporary folder (page, profile, output) that is deleted
 * afterwards; the process runs with a time limit and is killed after it (the job then retries, ADR-007); at most
 * {@code maxConcurrent} renders run at once. The page can reach nothing outside: no proxy, no extensions, no
 * background networking, and the HTML itself has a Content-Security-Policy that blocks every load.
 */
// req: ADR-009 #2 #3 #5, FR-RES-004, S5-T06
@Component
public class ChromiumPdfRenderer implements PdfRenderer {

    private static final Logger LOG = LoggerFactory.getLogger(ChromiumPdfRenderer.class);

    private final PdfProperties properties;
    private final Semaphore slots;

    /**
     * 생성자.
     * Creates the renderer.
     *
     * @param properties settings
     */
    public ChromiumPdfRenderer(PdfProperties properties) {
        this.properties = properties;
        this.slots = new Semaphore(Math.max(1, properties.maxConcurrent()));
    }

    @Override
    public byte[] render(String html) {
        String binary = properties.chromiumPath();
        if (binary == null || binary.isBlank() || !Files.isExecutable(Path.of(binary))) {
            throw new ApiException(ErrorCode.PDF_UNAVAILABLE);
        }
        long waitMillis = properties.timeout().toMillis();
        boolean acquired;
        try {
            acquired = slots.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for a PDF slot", e);
        }
        if (!acquired) {
            throw new IllegalStateException("no PDF slot free within " + properties.timeout());
        }
        Path dir = null;
        try {
            dir = Files.createTempDirectory("sms-pdf-");
            Path page = dir.resolve("page.html");
            Path out = dir.resolve("out.pdf");
            Files.writeString(page, html, StandardCharsets.UTF_8);
            Process process = new ProcessBuilder(command(binary, dir, page, out))
                    .redirectErrorStream(true)
                    .redirectOutput(dir.resolve("chromium.log").toFile())
                    .start();
            if (!process.waitFor(waitMillis, TimeUnit.MILLISECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new IllegalStateException("Chromium did not finish within " + properties.timeout());
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(out) || Files.size(out) == 0) {
                throw new IllegalStateException("Chromium failed (exit " + process.exitValue() + "): "
                        + tail(dir.resolve("chromium.log")));
            }
            return Files.readAllBytes(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while rendering a PDF", e);
        } finally {
            slots.release();
            delete(dir);
        }
    }

    /** The command line; package-private for the test. */
    List<String> command(String binary, Path dir, Path page, Path out) {
        List<String> c = new ArrayList<>(List.of(binary,
                "--headless",
                "--disable-gpu",
                "--disable-dev-shm-usage",
                "--disable-extensions",
                "--disable-background-networking",
                "--disable-sync",
                "--no-first-run",
                "--no-default-browser-check",
                "--no-proxy-server",
                "--no-pdf-header-footer",
                "--user-data-dir=" + dir.resolve("profile"),
                "--print-to-pdf=" + out));
        if (properties.noSandbox()) {
            c.add("--no-sandbox");
        }
        c.add(page.toUri().toString());
        return c;
    }

    private static String tail(Path log) {
        try {
            String text = Files.exists(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
            return text.length() > 500 ? text.substring(text.length() - 500) : text;
        } catch (IOException e) {
            return "(no log)";
        }
    }

    private static void delete(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            LOG.warn("Could not delete the PDF folder {}", dir, e);
        }
    }
}
