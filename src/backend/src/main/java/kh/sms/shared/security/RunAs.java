package kh.sms.shared.security;

import java.util.List;
import java.util.function.Supplier;
import kh.sms.shared.db.SystemScope;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 백그라운드 작업에서 특정 사용자로 실행 (그 사용자의 권한·RLS 그대로).
 * Runs work in a background thread as one user: the same permission checks and row-level security as that user's
 * own request, and system scope switched off. Used by the Telegram bot to answer a linked parent with exactly what
 * the parent may see (FR-PAR-004). Must be called outside any transaction, so each transaction inside starts with
 * the user's scope.
 */
// req: FR-PAR-004, ADR-006 (RLS), ADR-007
public final class RunAs {

    private RunAs() {
    }

    /**
     * 사용자로 실행한다.
     * Runs the action as the user.
     *
     * @param user   the user (roles and permissions loaded from the database)
     * @param action work
     * @param <T>    result type
     * @return the result
     */
    public static <T> T run(CurrentUser user, Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            return SystemScope.without(action);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
