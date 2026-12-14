package kh.sms.shared.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Chromium 실행 환경 테스트.
 * Chromium starts with a clean environment: no secret of the worker reaches it (SEC-03).
 */
// req: SEC-03 (release audit), ADR-009 #3
class ChromiumPdfRendererTest {

    @Test
    void chromiumGetsNoSecretFromTheWorker() {
        Map<String, String> parent = Map.of(
                "PATH", "/usr/bin",
                "LANG", "C.UTF-8",
                "DB_PASSWORD", "db-secret",
                "APP_SECURITY_JWT_PRIVATE_KEY", "jwt-secret",
                "APP_CRYPTO_KEYS", "column-secret",
                "APP_FILES_SIGNING_KEY", "sign-secret",
                "HOME", "/home/worker");
        Map<String, String> env = new HashMap<>(Map.of("APP_S3_SECRET_KEY", "s3-secret"));
        Path dir = Path.of("render-dir");

        ChromiumPdfRenderer.cleanEnvironment(env, parent, dir);

        assertThat(env).containsOnlyKeys("PATH", "LANG", "HOME", "TMPDIR");
        assertThat(env).containsEntry("PATH", "/usr/bin")
                .containsEntry("HOME", dir.toString())
                .containsEntry("TMPDIR", dir.toString());
        assertThat(env.values()).noneMatch(v -> v.contains("secret"));
    }
}
