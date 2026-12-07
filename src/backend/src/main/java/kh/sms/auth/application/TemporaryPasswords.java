package kh.sms.auth.application;

import java.security.SecureRandom;

/**
 * 임시 비밀번호 생성 (12자, 헷갈리는 문자 제외).
 * Generates temporary passwords: 12 characters without look-alike characters (0/O, 1/l/I).
 *
 * <p>Shown once to the admin who created or reset the account; never logged, never sent by Telegram
 * (BR-057). The user must change it at first login (BR-054).
 */
// req: BR-054, BR-057, FR-AUTH-003, FR-AUTH-007
public final class TemporaryPasswords {

    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789";
    private static final int LENGTH = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private TemporaryPasswords() {
    }

    /**
     * 새 임시 비밀번호.
     * Creates a new temporary password.
     *
     * @return the password
     */
    // req: BR-054
    public static String generate() {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
