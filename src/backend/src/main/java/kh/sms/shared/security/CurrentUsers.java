package kh.sms.shared.security;

import java.util.Optional;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 현재 요청의 로그인 사용자 조회.
 * Access to the logged-in user of the current request.
 */
// req: API §4
public final class CurrentUsers {

    private CurrentUsers() {
    }

    /**
     * 로그인 사용자가 있으면 돌려준다.
     * Returns the logged-in user, if any.
     *
     * @return the user
     */
    public static Optional<CurrentUser> find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CurrentUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /**
     * 로그인 사용자를 돌려주며, 없으면 UNAUTHENTICATED.
     * Returns the logged-in user or fails with {@code UNAUTHENTICATED}.
     *
     * @return the user
     */
    public static CurrentUser require() {
        return find().orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    }
}
