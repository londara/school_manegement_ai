package kh.sms.auth.security;

import java.io.Serial;
import org.springframework.security.core.AuthenticationException;

/**
 * 토큰의 권한 버전이 오래됨 → 클라이언트가 갱신해야 한다 (TOKEN_EXPIRED).
 * The token's permission version is outdated; the client must refresh ({@code TOKEN_EXPIRED}).
 */
// req: ADR-006 #7
public class StaleTokenException extends AuthenticationException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 생성자.
     * Creates the exception.
     */
    public StaleTokenException() {
        super("Permission version changed");
    }
}
