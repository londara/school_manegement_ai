package kh.sms.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.Arrays;
import kh.sms.support.FakeClamd;
import org.junit.jupiter.api.Test;

/**
 * clamd 클라이언트 (INSTREAM) 테스트.
 * The clamd client: clean, EICAR, large files in chunks, scanner errors and an unreachable scanner (RISK-022).
 */
// req: RISK-022, NFR-SEC-INPUT
class ClamdScannerTest {

    @Test
    void reportsEicarAsInfectedAndOtherFilesAsClean() throws Exception {
        try (FakeClamd clamd = new FakeClamd()) {
            ClamdScanner scanner = new ClamdScanner("127.0.0.1", clamd.port(), Duration.ofSeconds(5));

            assertThat(scanner.scan("hello".getBytes())).isEqualTo(VirusScanner.Verdict.CLEAN);
            VirusScanner.Verdict verdict = scanner.scan(FakeClamd.EICAR);
            assertThat(verdict.clean()).isFalse();
            assertThat(verdict.signature()).isEqualTo("Eicar-Test-Signature");
            assertThat(clamd.scans.get()).isEqualTo(2);
        }
    }

    @Test
    void sendsLargeFilesCompletelyInChunks() throws Exception {
        try (FakeClamd clamd = new FakeClamd()) {
            byte[] big = new byte[200_000];
            Arrays.fill(big, (byte) 'a');
            System.arraycopy(FakeClamd.EICAR, 0, big, 150_000, FakeClamd.EICAR.length);   // across chunk 3

            VirusScanner.Verdict verdict = new ClamdScanner("127.0.0.1", clamd.port(), Duration.ofSeconds(5)).scan(big);

            assertThat(clamd.lastStream).isEqualTo(big);
            assertThat(verdict.clean()).isFalse();
            assertThat(new ClamdScanner("127.0.0.1", clamd.port(), Duration.ofSeconds(5)).scan(new byte[0]).clean())
                    .isTrue();
        }
    }

    @Test
    void aScannerErrorIsNotACleanFile() throws Exception {
        try (FakeClamd clamd = new FakeClamd()) {
            clamd.reply = "INSTREAM size limit exceeded. ERROR";
            ClamdScanner scanner = new ClamdScanner("127.0.0.1", clamd.port(), Duration.ofSeconds(5));
            assertThatThrownBy(() -> scanner.scan("x".getBytes()))
                    .isInstanceOf(VirusScanner.ScannerUnavailableException.class)
                    .hasMessageContaining("size limit");
        }
    }

    @Test
    void anUnreachableScannerIsReported() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        ClamdScanner scanner = new ClamdScanner("127.0.0.1", port, Duration.ofSeconds(2));
        assertThatThrownBy(() -> scanner.scan("x".getBytes()))
                .isInstanceOf(VirusScanner.ScannerUnavailableException.class);
    }

    @Test
    void parsesClamdReplies() {
        assertThat(ClamdScanner.parse("stream: OK")).isEqualTo(VirusScanner.Verdict.CLEAN);
        assertThat(ClamdScanner.parse("stream: Win.Test.EICAR_HDB-1 FOUND").signature())
                .isEqualTo("Win.Test.EICAR_HDB-1");
        assertThat(ClamdScanner.parse("stream:  FOUND").signature()).isEqualTo("unknown");
        assertThatThrownBy(() -> ClamdScanner.parse(""))
                .isInstanceOf(VirusScanner.ScannerUnavailableException.class);
        assertThat(VirusScanner.NONE.scan(FakeClamd.EICAR).clean()).isTrue();
    }
}
