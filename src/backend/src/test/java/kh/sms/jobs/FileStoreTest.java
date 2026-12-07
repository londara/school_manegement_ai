package kh.sms.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * 파일 저장소·서명·이름 단위 테스트.
 * Unit tests: local and S3 stores, link signing key rules, safe file names.
 */
// req: S2-T03, ADR-002 (amended), ADR-004
class FileStoreTest {

    @Test
    void localStoreWritesReadsDeletesAndStaysInsideItsFolder(@TempDir Path dir) throws Exception {
        LocalFileStore local = new LocalFileStore(dir.resolve("files"));
        local.put("2030/01/01/abc", new byte[] {1, 2, 3}, "x");
        try (InputStream in = local.open("2030/01/01/abc")) {
            assertThat(in.readAllBytes()).containsExactly(1, 2, 3);
        }
        local.delete("2030/01/01/abc");
        local.delete("2030/01/01/abc");   // deleting twice is fine
        assertThat(Files.exists(dir.resolve("files/2030/01/01/abc"))).isFalse();
        assertThatThrownBy(() -> local.put("../escape", new byte[0], "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void s3StoreUsesPlainS3Calls() throws Exception {
        S3Client s3 = mock(S3Client.class);
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().build(), AbortableInputStream.create(new ByteArrayInputStream(new byte[] {9}))));
        S3FileStore store = new S3FileStore(s3, "sms-files");

        store.put("k1", new byte[] {7}, "application/x");
        ArgumentCaptor<PutObjectRequest> put = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(put.capture(), any(RequestBody.class));
        assertThat(put.getValue().bucket()).isEqualTo("sms-files");
        assertThat(put.getValue().key()).isEqualTo("k1");
        assertThat(put.getValue().contentType()).isEqualTo("application/x");

        try (InputStream in = store.open("k1")) {
            assertThat(in.readAllBytes()).containsExactly(9);
        }
        store.delete("k1");
        verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("sms-files").key("k1").build());
    }

    @Test
    void s3StoreNeedsConnectionSettings() {
        FileProperties s3Without = new FileProperties(FileProperties.Store.S3, null,
                new FileProperties.S3(null, "us-east-1", "b", null, null, true), Duration.ofMinutes(15), 1, Duration.ZERO,
                Duration.ZERO, null, true);
        assertThatThrownBy(() -> new FileStoreConfig().fileStore(s3Without)).isInstanceOf(IllegalStateException.class);
        FileProperties s3With = new FileProperties(FileProperties.Store.S3, null,
                new FileProperties.S3("http://localhost:8333", "us-east-1", "b", "ak", "sk", true), Duration.ofMinutes(15),
                1, Duration.ZERO, Duration.ZERO, null, true);
        assertThat(new FileStoreConfig().fileStore(s3With)).isInstanceOf(S3FileStore.class);
    }

    private static FileProperties withKey(String key, boolean generate) {
        return new FileProperties(FileProperties.Store.LOCAL, null, null, Duration.ofMinutes(15), 1, Duration.ZERO,
                Duration.ZERO, key, generate);
    }

    @Test
    void signingKeyComesFromTheSecretStoreOutsideLocalAndTest() {
        assertThatThrownBy(() -> new FileLinks(withKey(null, false), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("APP_FILES_SIGNING_KEY");
        assertThatThrownBy(() -> new FileLinks(withKey(Base64.getEncoder().encodeToString(new byte[8]), false),
                Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
        FileLinks configured = new FileLinks(withKey(Base64.getEncoder().encodeToString(new byte[32]), false),
                Clock.systemUTC());
        java.time.Instant exp = configured.expiryFromNow();
        String sig = configured.sign(5, 7, exp);
        assertThat(configured.valid(5, 7, exp, sig)).isTrue();
        assertThat(configured.valid(5, 8, exp, sig)).isFalse();   // bound to the user
        assertThat(configured.valid(5, 7, exp, null)).isFalse();
        assertThat(configured.expired(exp)).isFalse();
    }

    @Test
    void fileNamesAreCleaned() {
        assertThat(FileService.safeName("C:\\Users\\a\\សិស្ស ៧ក.xlsx")).isEqualTo("សិស្ស ៧ក.xlsx");
        assertThat(FileService.safeName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(FileService.safeName("a<b>|c.xlsx")).isEqualTo("a_b__c.xlsx");
        assertThat(FileService.safeName(".hidden")).isEqualTo("file.hidden");
        assertThat(FileService.safeName(null)).isEqualTo("file");
        assertThat(FileService.safeName("x".repeat(300) + ".xlsx")).hasSize(200).endsWith(".xlsx");
    }
}
