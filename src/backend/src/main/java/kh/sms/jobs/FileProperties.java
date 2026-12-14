package kh.sms.jobs;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 파일 저장소 설정 ({@code app.files.*}).
 * File storage settings ({@code app.files.*}).
 *
 * @param store             LOCAL (developer PC, tests) or S3 (SeaweedFS on the servers)
 * @param localDir          folder for LOCAL; empty = {@code ~/.sms/files}
 * @param s3                S3 connection (store = S3)
 * @param linkTtl           how long a download link works
 * @param uploadMaxBytes    largest upload
 * @param uploadRetention   uploads are deleted after this
 * @param resultRetention   generated files (reports, exports) are deleted after this
 * @param signingKey        Base64 HMAC key for download links (from the secret store)
 * @param generateIfMissing create a throw-away signing key when none is set (local / test only)
 */
// req: API §9.21, FR-OPS-002, ADR-002 (amended: SeaweedFS), ADR-004 (secrets)
@ConfigurationProperties("app.files")
public record FileProperties(
        @DefaultValue("LOCAL") Store store,
        String localDir,
        @DefaultValue S3 s3,
        @DefaultValue("15m") Duration linkTtl,
        @DefaultValue("10485760") long uploadMaxBytes,
        @DefaultValue("7d") Duration uploadRetention,
        @DefaultValue("7d") Duration resultRetention,
        String signingKey,
        @DefaultValue("false") boolean generateIfMissing) {

    /**
     * 파일 저장 위치 (로컬 디스크 / S3).
     * Where files are kept.
     */
    public enum Store {
        LOCAL,
        S3
    }

    /**
     * S3 연결 설정.
     * S3 connection.
     *
     * @param endpoint  e.g. {@code http://seaweedfs-s3:8333}
     * @param region    region name (SeaweedFS ignores it)
     * @param bucket    bucket
     * @param accessKey access key (secret)
     * @param secretKey secret key (secret)
     * @param pathStyle path-style addressing (needed by SeaweedFS)
     */
    public record S3(String endpoint, @DefaultValue("us-east-1") String region, @DefaultValue("sms-files") String bucket,
            String accessKey, String secretKey, @DefaultValue("true") boolean pathStyle) {
    }

    /**
     * 로컬 저장 폴더.
     * The local storage folder.
     *
     * @return the folder
     */
    public Path localRoot() {
        return localDir == null || localDir.isBlank()
                ? Path.of(System.getProperty("user.home"), ".sms", "files")
                : Path.of(localDir);
    }
}
