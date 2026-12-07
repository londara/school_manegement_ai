package kh.sms.jobs;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 짧게 유효한 다운로드 링크 서명.
 * Signs and checks short-lived download links: HMAC-SHA256 over file, user and expiry time.
 *
 * <p>The key comes from the secret store ({@code APP_FILES_SIGNING_KEY}); without it the app refuses to
 * start, except on a developer PC or in tests ({@code app.files.generate-if-missing}), where links then stop
 * working after a restart.
 */
// req: API-JOB-02 (short-lived link, 15 min), ADR-004 (keys from the secret store)
@Component
public class FileLinks {

    private static final Logger LOG = LoggerFactory.getLogger(FileLinks.class);
    private static final String HMAC = "HmacSHA256";

    private final byte[] key;
    private final FileProperties properties;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the signer.
     *
     * @param properties file settings
     * @param clock      clock
     */
    public FileLinks(FileProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        if (properties.signingKey() != null && !properties.signingKey().isBlank()) {
            this.key = Base64.getDecoder().decode(properties.signingKey().trim());
            if (key.length < 32) {
                throw new IllegalStateException("app.files.signing-key must be at least 32 bytes (Base64)");
            }
        } else if (properties.generateIfMissing()) {
            this.key = new byte[32];
            new SecureRandom().nextBytes(this.key);
            LOG.warn("No app.files.signing-key: using a throw-away key (download links end on restart)");
        } else {
            throw new IllegalStateException("app.files.signing-key (APP_FILES_SIGNING_KEY) is required");
        }
    }

    /**
     * 링크 만료 시각.
     * When a link made now expires.
     *
     * @return expiry time
     */
    public Instant expiryFromNow() {
        return clock.instant().plus(properties.linkTtl()).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    }

    /**
     * 서명을 만든다.
     * Signs a link.
     *
     * @param fileId  file ID
     * @param userId  user the link is for
     * @param expires expiry time
     * @return URL-safe signature
     */
    public String sign(long fileId, long userId, Instant expires) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            byte[] sig = mac.doFinal((fileId + ":" + userId + ":" + expires.getEpochSecond())
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 서명이 맞는지 (상수 시간 비교).
     * Tells whether the signature is right, comparing in constant time.
     *
     * @param fileId    file ID
     * @param userId    user
     * @param expires   expiry time from the link
     * @param signature signature from the link
     * @return {@code true} when valid (expiry is checked separately)
     */
    public boolean valid(long fileId, long userId, Instant expires, String signature) {
        if (signature == null) {
            return false;
        }
        return MessageDigest.isEqual(sign(fileId, userId, expires).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * 만료되었는지.
     * Tells whether the time has passed.
     *
     * @param expires expiry time
     * @return {@code true} when expired
     */
    public boolean expired(Instant expires) {
        return !clock.instant().isBefore(expires);
    }
}
