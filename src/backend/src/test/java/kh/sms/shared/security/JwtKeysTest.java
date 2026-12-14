package kh.sms.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import kh.sms.auth.security.JwtConfig;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * JWT 키 로딩: PEM 설정, 생성 허용, 설정 없음 → 시작 거부.
 * JWT key loading: from PEM, generated when allowed, refusal to start without keys (ADR-004 §2.3).
 */
// req: NFR-SEC-AUTH, ADR-006 #2
class JwtKeysTest {

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder().encodeToString(der) + "\n-----END " + type + "-----";
    }

    private static SecurityProperties.Jwt jwt(String priv, String pub, boolean generate) {
        return new SecurityProperties.Jwt(priv, pub, "kid-1", "school-sms", Duration.ofMinutes(15), generate, null, null);
    }

    @Test
    void loadsConfiguredPemKeys() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = gen.generateKeyPair();
        JwtKeys keys = JwtKeys.from(jwt(pem("PRIVATE KEY", pair.getPrivate().getEncoded()),
                pem("PUBLIC KEY", pair.getPublic().getEncoded()), false));
        assertThat(keys.keyId()).isEqualTo("kid-1");
        assertThat(keys.publicKey().getW()).isEqualTo(((java.security.interfaces.ECPublicKey) pair.getPublic()).getW());
    }

    @Test
    void generatesOnlyWhenAllowed() {
        assertThat(JwtKeys.from(jwt(null, null, true)).keyId()).isEqualTo("kid-1-generated");
        assertThatThrownBy(() -> JwtKeys.from(jwt(null, null, false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("No JWT signing key");
        assertThatThrownBy(() -> JwtKeys.from(jwt(" ", "", false))).isInstanceOf(IllegalStateException.class);
    }

    // req: release review SEC-03 (the worker pod gets no signing key)
    @Test
    void aProcessThatIssuesNoTokensStartsWithoutTheSigningKey() {
        assertThat(JwtKeys.from(jwt(null, null, false), false).keyId()).isEqualTo("kid-1-unused");
        // the API still refuses to start without it
        assertThatThrownBy(() -> JwtKeys.from(jwt(null, null, false), true)).isInstanceOf(IllegalStateException.class);
    }

    private static KeyPair pair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        return gen.generateKeyPair();
    }

    private static SecurityProperties.Jwt rotating(KeyPair current, KeyPair previous, String previousKid) {
        return new SecurityProperties.Jwt(pem("PRIVATE KEY", current.getPrivate().getEncoded()),
                pem("PUBLIC KEY", current.getPublic().getEncoded()), "kid-2", "school-sms", Duration.ofMinutes(15),
                false, previous == null ? null : pem("PUBLIC KEY", previous.getPublic().getEncoded()), previousKid);
    }

    private static String token(JwtKeys keys) {
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.ES256).keyId(keys.keyId()).build();
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("school-sms").subject("1").issuedAt(now)
                .expiresAt(now.plusSeconds(600)).build();
        return new JwtConfig().jwtEncoder(keys).encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static SecurityProperties props(SecurityProperties.Jwt jwt) {
        return new SecurityProperties(jwt, null, null, null);
    }

    // req: ADR-004 (two active keys during a rotation), KM-1 (release audit)
    @Test
    void duringARotationTokensOfThePreviousKeyStayValid() throws Exception {
        KeyPair old = pair();
        KeyPair current = pair();
        JwtKeys oldKeys = JwtKeys.from(new SecurityProperties.Jwt(pem("PRIVATE KEY", old.getPrivate().getEncoded()),
                pem("PUBLIC KEY", old.getPublic().getEncoded()), "kid-1", "school-sms", Duration.ofMinutes(15), false,
                null, null));
        String oldToken = token(oldKeys);

        SecurityProperties.Jwt both = rotating(current, old, "kid-1");
        JwtKeys rotated = JwtKeys.from(both);
        assertThat(rotated.previousKeyId()).isEqualTo("kid-1");
        assertThat(new JwtConfig().jwtDecoder(rotated, props(both)).decode(oldToken).getSubject()).isEqualTo("1");
        assertThat(new JwtConfig().jwtDecoder(rotated, props(both)).decode(token(rotated)).getSubject())
                .isEqualTo("1");

        // after the rotation the old key is removed: its tokens are refused
        SecurityProperties.Jwt only = rotating(current, null, null);
        assertThatThrownBy(() -> new JwtConfig().jwtDecoder(JwtKeys.from(only), props(only)).decode(oldToken))
                .isInstanceOf(JwtException.class);
        // the previous key needs its own key ID
        assertThatThrownBy(() -> JwtKeys.from(rotating(current, old, "kid-2")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("own key ID");
    }

    @Test
    void rejectsBrokenKeys() {
        String garbage = pem("PRIVATE KEY", new byte[] {1, 2, 3});
        assertThatThrownBy(() -> JwtKeys.from(jwt(garbage, garbage, false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Invalid JWT key");
    }
}
