package kh.sms.shared.pdf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
 * background networking, and the HTML itself has a Content-Security-Policy that blocks every load. The process
 * gets a clean environment, so no secret of the worker reaches it.
 */
// req: ADR-009 #2 #3 #5, FR-RES-004, S5-T06
@Component
public class ChromiumPdfRenderer implements PdfRenderer {

    private static final Logger LOG = LoggerFactory.getLogger(ChromiumPdfRenderer.class);

    /** Environment names Chromium may keep: none of them holds a secret. */
    private static final List<String> SAFE_ENV =
            List.of("PATH", "LANG", "LC_ALL", "TZ", "FONTCONFIG_PATH", "FONTCONFIG_FILE", "SystemRoot");

    private final PdfProperties properties;
    private final Semaphore slots;
    /** Whether this process was made non-dumpable before an unsandboxed render (N-05); set once. */
    private volatile Boolean parentProtected;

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
        requireProtectedParent();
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
            ProcessBuilder builder = new ProcessBuilder(command(binary, dir, page, out))
                    .redirectErrorStream(true)
                    .redirectOutput(dir.resolve("chromium.log").toFile());
            cleanEnvironment(builder.environment(), System.getenv(), dir);
            Process process = builder.start();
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

    /**
     * 샌드박스 없이 실행할 때 부모 프로세스 보호 (N-05).
     * Without Chromium's sandbox, a renderer exploit runs as the worker's user. On Linux the worker is therefore made
     * non-dumpable before the first such render, so the child cannot read the worker's secrets from {@code /proc}
     * (re-review N3-04). If that fails, no unsandboxed Chromium is started at all: PDFs are unavailable (the screen
     * report book still works) rather than unprotected.
     */
    // req: N-05, re-review N3-04, ADR-009 #3
    void requireProtectedParent() {
        if (!properties.noSandbox() || !NonDumpable.supported()) {
            return;
        }
        Boolean done = parentProtected;
        if (done == null) {
            synchronized (this) {
                done = parentProtected;
                if (done == null) {
                    done = NonDumpable.apply();
                    parentProtected = done;
                    if (done) {
                        LOG.info("PDF: Chromium runs without its sandbox; the worker is non-dumpable (N-05)");
                    } else {
                        LOG.error("PDF: could not make the worker non-dumpable; PDFs are off while the sandbox is off");
                    }
                }
            }
        }
        if (!done) {
            throw new ApiException(ErrorCode.PDF_UNAVAILABLE);
        }
    }

    /**
     * Chromium 환경 변수 정리: 비밀 값이 들어 있는 작업자 환경을 넘기지 않는다 (SEC-03).
     * Gives Chromium a clean environment: the worker's environment holds the database password, the JWT private
     * key, the column keys and the S3 keys, and a renderer bug could read them from {@code /proc/self/environ}.
     * Only a few harmless names are copied; HOME and the temporary folder point into the render's own folder.
     * Package-private for the test.
     *
     * @param env    the child's environment, changed in place
     * @param parent the worker's environment
     * @param dir    the render's temporary folder
     */
    // req: SEC-03 (release audit), ADR-009 #3
    static void cleanEnvironment(Map<String, String> env, Map<String, String> parent, Path dir) {
        env.clear();
        for (String name : SAFE_ENV) {
            String value = parent.get(name);
            if (value != null) {
                env.put(name, value);
            }
        }
        env.put("HOME", dir.toString());
        env.put("TMPDIR", dir.toString());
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
