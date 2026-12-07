package kh.sms.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;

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
        return new SecurityProperties.Jwt(priv, pub, "kid-1", "school-sms", Duration.ofMinutes(15), generate);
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

    @Test
    void rejectsBrokenKeys() {
        String garbage = pem("PRIVATE KEY", new byte[] {1, 2, 3});
        assertThatThrownBy(() -> JwtKeys.from(jwt(garbage, garbage, false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Invalid JWT key");
    }
}
