package kh.sms.shared.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 보안 설정 ({@code app.security.*}). 키·비밀번호는 환경 변수 / Vault 에서만 온다.
 * Security settings ({@code app.security.*}). Keys and passwords come only from environment variables or Vault.
 *
 * @param jwt      access-token settings
 * @param session  refresh-token / session settings
 * @param password password hashing and rules
 * @param lockout  wrong-password lockout
 */
// req: ADR-006, NFR-SEC-AUTH, BR-054, BR-055
@ConfigurationProperties(prefix = "app.security")
public record SecurityProperties(
        @DefaultValue Jwt jwt,
        @DefaultValue Session session,
        @DefaultValue Password password,
        @DefaultValue Lockout lockout) {

    /**
     * 액세스 토큰 설정.
     * Access token settings.
     *
     * @param privateKey        EC P-256 private key, PKCS#8 PEM (from the secret store)
     * @param publicKey         matching public key, X.509 PEM
     * @param keyId             key ID ({@code kid}) for rotation
     * @param issuer            token issuer
     * @param accessTtl         access token lifetime (15 minutes)
     * @param generateIfMissing create a throw-away key when none is configured (local / test only)
     * @param previousPublicKey the key being rotated out, X.509 PEM: tokens it signed stay valid until they expire
     *                          (two active keys during a rotation, ADR-004, KM-1); empty outside a rotation
     * @param previousKeyId     its key ID ({@code kid})
     */
    public record Jwt(
            String privateKey,
            String publicKey,
            @DefaultValue("sms-1") String keyId,
            @DefaultValue("school-sms") String issuer,
            @DefaultValue("15m") Duration accessTtl,
            @DefaultValue("false") boolean generateIfMissing,
            String previousPublicKey,
            String previousKeyId) {
    }

    /**
     * 세션 설정.
     * Session settings.
     *
     * @param refreshTtl   refresh token lifetime (30 days)
     * @param secureCookie send cookies with the Secure flag (always true outside tests)
     */
    public record Session(
            @DefaultValue("30d") Duration refreshTtl,
            @DefaultValue("true") boolean secureCookie) {
    }

    /**
     * 비밀번호 설정 (Argon2id).
     * Password settings (Argon2id).
     *
     * @param minLength   minimum length (8)
     * @param memoryKb    Argon2 memory in KiB
     * @param iterations  Argon2 iterations
     * @param parallelism Argon2 parallelism
     * @param maxConcurrent hashes allowed at the same time; 0 = half the CPU cores (S3-T11)
     * @param waitTimeout   how long a login may wait for a free hash slot before "busy, try again"
     * @param temporaryTtl  how long a temporary password works before a new one must be issued (RA-5-06, 72 h)
     */
    public record Password(
            @DefaultValue("8") int minLength,
            @DefaultValue("19456") int memoryKb,
            @DefaultValue("2") int iterations,
            @DefaultValue("1") int parallelism,
            @DefaultValue("0") int maxConcurrent,
            @DefaultValue("10s") Duration waitTimeout,
            @DefaultValue("72h") Duration temporaryTtl) {
    }

    /**
     * 잠금 설정.
     * Lockout settings.
     *
     * @param maxFailures wrong passwords before the lock (5)
     * @param duration    lock duration (15 minutes)
     */
    public record Lockout(
            @DefaultValue("5") int maxFailures,
            @DefaultValue("15m") Duration duration) {
    }
}
