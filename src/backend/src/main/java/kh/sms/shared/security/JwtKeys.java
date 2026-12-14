package kh.sms.shared.security;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JWT 서명 키 (ES256, P-256).
 * JWT signing keys (ES256 on curve P-256).
 *
 * <p>Production keys come from the secret store (ADR-004 §2.3). A generated key is allowed only when
 * {@code app.security.jwt.generate-if-missing=true} (local and test profiles): tokens then die on restart
 * and differ between instances, so it must never be used on servers.
 *
 * <p>During a rotation (ADR-004: every 90 days, two active keys) the previous public key is also loaded, so
 * access tokens it signed are still accepted until they expire (15 minutes); new tokens use the new key only.
 *
 * @param keyId             key ID
 * @param privateKey        private key
 * @param publicKey         public key
 * @param previousKeyId     key ID of the key being rotated out, or {@code null}
 * @param previousPublicKey public key being rotated out, or {@code null}
 */
// req: NFR-SEC-AUTH, ADR-006 #2, ADR-004 (key rotation, KM-1)
public record JwtKeys(String keyId, ECPrivateKey privateKey, ECPublicKey publicKey, String previousKeyId,
        ECPublicKey previousPublicKey) {

    private static final Logger LOG = LoggerFactory.getLogger(JwtKeys.class);

    /**
     * 설정에서 키를 읽거나 (허용 시) 생성한다.
     * Loads the keys from settings, or generates them when allowed.
     *
     * @param jwt JWT settings
     * @return the keys
     */
    // req: ADR-006 #2
    public static JwtKeys from(SecurityProperties.Jwt jwt) {
        return from(jwt, true);
    }

    /**
     * 설정에서 키를 읽는다. 토큰을 발급하지 않는 프로세스(워커)는 서명 키 없이 시작한다.
     * Loads the keys; a process that never issues tokens (the worker) may start without the signing key, which
     * then never reaches it (release review SEC-03).
     *
     * @param jwt   JWT settings
     * @param signs whether this process issues tokens
     * @return the keys
     */
    // req: ADR-006 #2, release review SEC-03
    public static JwtKeys from(SecurityProperties.Jwt jwt, boolean signs) {
        boolean configured = jwt.privateKey() != null && !jwt.privateKey().isBlank()
                && jwt.publicKey() != null && !jwt.publicKey().isBlank();
        try {
            if (configured) {
                KeyFactory kf = KeyFactory.getInstance("EC");
                ECPrivateKey priv = (ECPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(pem(jwt.privateKey())));
                ECPublicKey pub = (ECPublicKey) kf.generatePublic(new X509EncodedKeySpec(pem(jwt.publicKey())));
                ECPublicKey previous = null;
                if (jwt.previousPublicKey() != null && !jwt.previousPublicKey().isBlank()) {
                    if (jwt.previousKeyId() == null || jwt.previousKeyId().isBlank()
                            || jwt.previousKeyId().equals(jwt.keyId())) {
                        throw new IllegalStateException("The previous JWT key needs its own key ID "
                                + "(APP_SECURITY_JWT_PREVIOUS_KEY_ID), different from the current one");
                    }
                    previous = (ECPublicKey) kf.generatePublic(new X509EncodedKeySpec(pem(jwt.previousPublicKey())));
                }
                return new JwtKeys(jwt.keyId(), priv, pub, previous == null ? null : jwt.previousKeyId(), previous);
            }
            if (!signs) {
                // never used to sign: a throw-away pair only satisfies the encoder bean
                KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
                gen.initialize(new ECGenParameterSpec("secp256r1"));
                KeyPair pair = gen.generateKeyPair();
                LOG.info("No JWT signing key in this process: it issues no tokens.");
                return new JwtKeys(jwt.keyId() + "-unused", (ECPrivateKey) pair.getPrivate(),
                        (ECPublicKey) pair.getPublic(), null, null);
            }
            if (!jwt.generateIfMissing()) {
                throw new IllegalStateException("No JWT signing key configured: set APP_SECURITY_JWT_PRIVATE_KEY and "
                        + "APP_SECURITY_JWT_PUBLIC_KEY (EC P-256, PEM) from the secret store");
            }
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair = gen.generateKeyPair();
            LOG.warn("Using a generated JWT key (local/test only). Tokens become invalid on restart.");
            return new JwtKeys(jwt.keyId() + "-generated", (ECPrivateKey) pair.getPrivate(),
                    (ECPublicKey) pair.getPublic(), null, null);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Invalid JWT key configuration", e);
        }
    }

    private static byte[] pem(String pem) {
        String body = pem.replaceAll("-----(BEGIN|END) [A-Z ]+-----", "").replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }
}
