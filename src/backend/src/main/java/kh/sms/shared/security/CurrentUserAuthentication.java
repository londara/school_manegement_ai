package kh.sms.shared.security;

import java.io.Serial;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 인증 결과: 주체는 {@link CurrentUser}, 권한은 권한 코드.
 * Authentication whose principal is the {@link CurrentUser}; authorities are the permission codes.
 */
// req: API §4
public class CurrentUserAuthentication extends AbstractAuthenticationToken {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient CurrentUser user;

    /**
     * 생성자.
     * Creates an authenticated token.
     *
     * @param user the logged-in user
     */
    public CurrentUserAuthentication(CurrentUser user) {
        super(user.permissions().stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList()));
        this.user = user;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public CurrentUser getPrincipal() {
        return user;
    }

    @Override
    public String getName() {
        return Long.toString(user.userId());
    }
}
