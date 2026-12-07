package kh.sms.auth.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 인증 도우미 단위 테스트: 기기 이름, 임시 비밀번호, 토큰 해시.
 * Unit tests: device names, temporary passwords, refresh-token generation and hashing.
 */
// req: FR-AUTH-005 (device list), BR-054, NFR-SEC-AUTH
class AuthHelpersTest {

    @Test
    void deviceNames() {
        assertThat(SessionService.deviceName(null)).isEqualTo("Unknown device");
        assertThat(SessionService.deviceName("Mozilla/5.0 (Linux; Android 14) Chrome/130.0 Mobile"))
                .isEqualTo("Android – Chrome");
        assertThat(SessionService.deviceName("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0) Version/18.0 Safari/604.1"))
                .isEqualTo("iOS – Safari");
        assertThat(SessionService.deviceName("Mozilla/5.0 (Windows NT 10.0) Chrome/130 Safari/537 Edg/130"))
                .isEqualTo("Windows – Edge");
        assertThat(SessionService.deviceName("Mozilla/5.0 (Macintosh; Intel Mac OS X 14) Firefox/131.0"))
                .isEqualTo("macOS – Firefox");
        assertThat(SessionService.deviceName("Mozilla/5.0 (X11; Linux x86_64) Telegram")).isEqualTo("Linux – Telegram");
        assertThat(SessionService.deviceName("curl/8.0")).isEqualTo("Other – App");
        assertThat(SessionService.deviceName("(iPad) Chrome/1")).isEqualTo("iOS – Chrome");
    }

    @Test
    void temporaryPasswordsAreLongRandomAndUnambiguous() {
        String a = TemporaryPasswords.generate();
        String b = TemporaryPasswords.generate();
        assertThat(a).hasSize(12).doesNotContain("0", "O", "1", "l", "I").isNotEqualTo(b);
    }

    @Test
    void refreshTokensAreRandomAndHashed() {
        String token = SessionService.newRefreshToken();
        assertThat(token).hasSizeGreaterThanOrEqualTo(43).isNotEqualTo(SessionService.newRefreshToken());
        assertThat(SessionService.sha256(token)).hasSize(64).isEqualTo(SessionService.sha256(token));
    }
}
