package kh.sms.jobs;

import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

/**
 * 설정에 따라 파일 저장소를 고른다.
 * Chooses the file store from {@code app.files.store}.
 */
// req: ADR-002 (amended), ADR-004 (S3 keys from the secret store)
@Configuration(proxyBeanMethods = false)
public class FileStoreConfig {

    /**
     * 파일 저장소.
     * The file store.
     *
     * @param properties file settings
     * @return LOCAL or S3 store
     */
    @Bean
    public FileStore fileStore(FileProperties properties) {
        if (properties.store() == FileProperties.Store.LOCAL) {
            return new LocalFileStore(properties.localRoot());
        }
        FileProperties.S3 cfg = properties.s3();
        if (cfg.endpoint() == null || cfg.accessKey() == null || cfg.secretKey() == null) {
            throw new IllegalStateException("app.files.s3.endpoint, access-key and secret-key are required for S3");
        }
        S3Client client = S3Client.builder()
                .endpointOverride(URI.create(cfg.endpoint()))
                .region(Region.of(cfg.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(cfg.accessKey(), cfg.secretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(cfg.pathStyle()).build())
                .httpClient(UrlConnectionHttpClient.create())
                .build();
        return new S3FileStore(client, cfg.bucket());
    }
}
