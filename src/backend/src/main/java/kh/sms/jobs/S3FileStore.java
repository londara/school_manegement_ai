package kh.sms.jobs;

import java.io.InputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * S3 저장소 (서버의 SeaweedFS).
 * File store on the S3 API — SeaweedFS in the data center (ADR-002 amended). Plain S3 calls only, so the
 * storage product can change later without code changes.
 */
// req: ADR-002 (amended 2026-12-03), ADR-004 #4 (volume encryption)
public class S3FileStore implements FileStore {

    private final S3Client s3;
    private final String bucket;

    /**
     * 생성자.
     * Creates the store.
     *
     * @param s3     S3 client
     * @param bucket bucket
     */
    public S3FileStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public void put(String key, byte[] content, String contentType) {
        // Encryption at rest comes from the encrypted volumes under SeaweedFS (ADR-004 #4).
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).build(),
                RequestBody.fromBytes(content));
    }

    @Override
    public InputStream open(String key) {
        return s3.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());
    }

    @Override
    public boolean exists(String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    @Override
    public void delete(String key) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
    }
}
