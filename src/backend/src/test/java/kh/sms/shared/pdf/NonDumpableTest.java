package kh.sms.shared.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * 작업자를 덤프 불가로 만들면 같은 사용자의 자식이 비밀을 읽지 못한다.
 * A non-dumpable worker's environment cannot be read by a child of the same user, which is what an exploited,
 * unsandboxed Chromium would be (N-05, re-review N3-04). The attack is run for real on Linux (CI).
 */
// req: N-05, re-review N3-04
class NonDumpableTest {

    @Test
    @EnabledOnOs(OS.LINUX)
    void aChildOfTheSameUserCannotReadTheWorkersEnvironment() throws Exception {
        assumeThat(System.getProperty("user.name")).as("root can read any process").isNotEqualTo("root");
        long pid = ProcessHandle.current().pid();
        if (NonDumpable.current().orElse(-1) == 1) {
            // before: the same user reads it freely (this is the gap N-05 describes)
            assertThat(readEnvironment(pid)).isZero();
        }
        assertThat(NonDumpable.apply()).isTrue();
        assertThat(NonDumpable.current()).contains(0);
        // after: the same read is refused
        assertThat(readEnvironment(pid)).isNotZero();
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void anUnsandboxedRendererProtectsTheWorkerFirst() {
        ChromiumPdfRenderer renderer = new ChromiumPdfRenderer(
                new PdfProperties("/none", Duration.ofSeconds(5), 1, true));
        renderer.requireProtectedParent();
        assertThat(NonDumpable.current()).contains(0);
    }

    @Test
    @DisabledOnOs(OS.LINUX)
    void elsewhereNothingIsChanged() {
        assertThat(NonDumpable.supported()).isFalse();
        assertThat(NonDumpable.apply()).isFalse();
        assertThat(NonDumpable.current()).isEmpty();
        // the renderer does not refuse to work on a developer PC
        new ChromiumPdfRenderer(new PdfProperties("/none", Duration.ofSeconds(5), 1, true)).requireProtectedParent();
    }

    /** Exit code of {@code cat /proc/<pid>/environ} run as a child of this process. */
    private static int readEnvironment(long pid) throws Exception {
        Process p = new ProcessBuilder("cat", "/proc/" + pid + "/environ").redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        return p.waitFor();
    }
}
