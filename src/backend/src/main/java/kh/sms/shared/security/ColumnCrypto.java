package kh.sms.shared.security;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.stereotype.Component;

/**
 * 컬럼 암호화 (AES-256-GCM, 키 ID 로 교체 지원).
 * Application-level column encryption for class S fields: AES-256-GCM with a random 96-bit IV, the key ID
 * stored next to the value so keys can be rotated (ADR-004 §2.3: yearly, with a re-encryption job).
 *
 * <p>Value layout: {@code IV (12 bytes) || ciphertext || tag (16 bytes)}. The caller passes associated data
 * (for example {@code "students.sensitive:" + id}) so a value copied to another row does not decrypt.
 *
 * <p>Keys: {@code APP_CRYPTO_KEYS} = {@code "1:<base64 32 bytes>,2:<base64>"} and {@code APP_CRYPTO_ACTIVE_KEY_ID}
 * from the secret store. Without keys the app refuses to start, except when {@code app.crypto.local-key-file}
 * is set (developer PC, tests): a key is then created once in that file, outside the repository.
 */
// req: ADR-004 §2.1 class S, §2.2 #5, §2.3, NFR-SEC-PII, CONST-LEGAL (children's data)
@Component
public class ColumnCrypto {

    private static final Logger LOG = LoggerFactory.getLogger(ColumnCrypto.class);
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    /**
     * 설정 ({@code app.crypto.*}).
     * Settings.
     *
     * @param keys         key ID → Base64 AES-256 key, e.g. {@code 1:AAAA...,2:BBBB...}
     * @param activeKeyId  key used for new values
     * @param localKeyFile developer / test only: file holding a generated key (ID 1)
     * @param required     refuse to start without keys (false only in the migrate profile, which never
     *                     touches encrypted columns)
     */
    @ConfigurationProperties("app.crypto")
    public record Properties(String keys, @DefaultValue("1") int activeKeyId, String localKeyFile,
            @DefaultValue("true") boolean required) {
    }

    /**
     * 암호화 결과.
     * An encrypted value with the ID of its key.
     *
     * @param keyId key ID
     * @param value IV + ciphertext + tag
     */
    public record Sealed(int keyId, byte[] value) {
    }

    private final Map<Integer, SecretKey> keys;
    private final int activeKeyId;
    private final SecureRandom random = new SecureRandom();

    /**
     * 생성자: 키 적재 (없으면 시작 거부).
     * Loads the keys; refuses to start without them.
     *
     * @param properties settings
     */
    public ColumnCrypto(Properties properties) {
        this.keys = load(properties);
        this.activeKeyId = properties.activeKeyId();
        if (keys.isEmpty()) {
            LOG.info("Column encryption disabled in this process (app.crypto.required=false)");
        } else if (!keys.containsKey(activeKeyId)) {
            throw new IllegalStateException("app.crypto.active-key-id " + activeKeyId + " has no key");
        }
    }

    /**
     * 암호화 (활성 키).
     * Encrypts with the active key.
     *
     * @param plain          plain text
     * @param associatedData data bound to the value (row identity)
     * @return the sealed value
     */
    // req: ADR-004 §2.2 #5
    public Sealed encrypt(String plain, String associatedData) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            SecretKey key = keys.get(activeKeyId);
            if (key == null) {
                throw new IllegalStateException("No column-encryption key in this process");
            }
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return new Sealed(activeKeyId, ByteBuffer.allocate(IV_BYTES + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Column encryption failed", e);
        }
    }

    /**
     * 복호화.
     * Decrypts a value; fails when the key is unknown, the value was changed or it belongs to another row.
     *
     * @param keyId          key ID stored with the value
     * @param value          IV + ciphertext + tag
     * @param associatedData the same associated data used to encrypt
     * @return plain text
     */
    // req: ADR-004 §2.2 #5
    public String decrypt(int keyId, byte[] value, String associatedData) {
        SecretKey key = keys.get(keyId);
        if (key == null) {
            throw new IllegalStateException("Unknown column key " + keyId);
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, value, 0, IV_BYTES));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(value, IV_BYTES, value.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Column decryption failed", e);
        }
    }

    private static Map<Integer, SecretKey> load(Properties p) {
        Map<Integer, SecretKey> result = new HashMap<>();
        if (p.keys() != null && !p.keys().isBlank()) {
            for (String entry : p.keys().split(",")) {
                String[] parts = entry.trim().split(":", 2);
                if (parts.length != 2) {
                    throw new IllegalStateException("app.crypto.keys must look like 1:<base64>,2:<base64>");
                }
                result.put(Integer.valueOf(parts[0].trim()), key(Base64.getDecoder().decode(parts[1].trim())));
            }
            return result;
        }
        if ((p.localKeyFile() == null || p.localKeyFile().isBlank()) && !p.required()) {
            return result;
        }
        if (p.localKeyFile() == null || p.localKeyFile().isBlank()) {
            throw new IllegalStateException("No column-encryption key: set APP_CRYPTO_KEYS from the secret store");
        }
        Path file = Path.of(p.localKeyFile().replace("~", System.getProperty("user.home")));
        try {
            if (!Files.exists(file)) {
                byte[] fresh = new byte[32];
                new SecureRandom().nextBytes(fresh);
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.writeString(file, Base64.getEncoder().encodeToString(fresh));
                LOG.warn("Created a local column-encryption key (developer / test only)");
            }
            result.put(1, key(Base64.getDecoder().decode(Files.readString(file).trim())));
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read or create the local column key", e);
        }
    }

    private static SecretKey key(byte[] raw) {
        if (raw.length != 32) {
            throw new IllegalStateException("Column keys must be 32 bytes (AES-256)");
        }
        return new SecretKeySpec(raw, "AES");
    }
}
