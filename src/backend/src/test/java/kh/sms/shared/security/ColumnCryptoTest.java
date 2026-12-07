package kh.sms.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 컬럼 암호화 테스트.
 * Column encryption: round trip, row binding, tampering, key rotation, start-up rules.
 */
// req: ADR-004 §2.2 #5, §2.3, NFR-SEC-PII
class ColumnCryptoTest {

    private static String key(int fill) {
        byte[] raw = new byte[32];
        java.util.Arrays.fill(raw, (byte) fill);
        return Base64.getEncoder().encodeToString(raw);
    }

    @Test
    void encryptsBindsToTheRowAndDetectsTampering() {
        ColumnCrypto crypto = new ColumnCrypto(new ColumnCrypto.Properties("1:" + key(1), 1, null, true));
        ColumnCrypto.Sealed a = crypto.encrypt("{\"ethnicity\":\"Kreung\"}", "students.sensitive:1");
        ColumnCrypto.Sealed b = crypto.encrypt("{\"ethnicity\":\"Kreung\"}", "students.sensitive:1");
        assertThat(a.value()).isNotEqualTo(b.value());     // random IV
        assertThat(crypto.decrypt(a.keyId(), a.value(), "students.sensitive:1")).contains("Kreung");
        assertThatThrownBy(() -> crypto.decrypt(1, a.value(), "students.sensitive:2"))
                .isInstanceOf(IllegalStateException.class);
        byte[] changed = a.value().clone();
        changed[changed.length - 1] ^= 1;
        assertThatThrownBy(() -> crypto.decrypt(1, changed, "students.sensitive:1"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> crypto.decrypt(7, a.value(), "students.sensitive:1"))
                .hasMessageContaining("Unknown column key");
    }

    @Test
    void rotationKeepsOldValuesReadable() {
        ColumnCrypto before = new ColumnCrypto(new ColumnCrypto.Properties("1:" + key(1), 1, null, true));
        ColumnCrypto.Sealed old = before.encrypt("x", "r");
        ColumnCrypto after = new ColumnCrypto(new ColumnCrypto.Properties("1:" + key(1) + ", 2:" + key(2), 2, null,
                true));
        assertThat(after.decrypt(old.keyId(), old.value(), "r")).isEqualTo("x");
        assertThat(after.encrypt("y", "r").keyId()).isEqualTo(2);
    }

    @Test
    void startUpRules(@TempDir Path dir) throws Exception {
        assertThatThrownBy(() -> new ColumnCrypto(new ColumnCrypto.Properties(null, 1, null, true)))
                .hasMessageContaining("APP_CRYPTO_KEYS");
        assertThatThrownBy(() -> new ColumnCrypto(new ColumnCrypto.Properties("1:" + key(1), 2, null, true)))
                .hasMessageContaining("active-key-id");
        assertThatThrownBy(() -> new ColumnCrypto(new ColumnCrypto.Properties("1:AAAA", 1, null, true)))
                .hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> new ColumnCrypto(new ColumnCrypto.Properties("nokey", 1, null, true)))
                .hasMessageContaining("1:<base64>");
        // migrate profile: no keys, nothing encrypted
        ColumnCrypto off = new ColumnCrypto(new ColumnCrypto.Properties(null, 1, null, false));
        assertThatThrownBy(() -> off.encrypt("x", "r")).hasMessageContaining("No column-encryption key");
        // developer PC: the key is created once and reused
        Path file = dir.resolve("sub/column-key");
        ColumnCrypto first = new ColumnCrypto(new ColumnCrypto.Properties(null, 1, file.toString(), true));
        ColumnCrypto.Sealed sealed = first.encrypt("kept", "r");
        assertThat(Files.exists(file)).isTrue();
        ColumnCrypto second = new ColumnCrypto(new ColumnCrypto.Properties(null, 1, file.toString(), true));
        assertThat(second.decrypt(sealed.keyId(), sealed.value(), "r")).isEqualTo("kept");
    }
}
