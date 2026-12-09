package kh.sms.shared.db;

import java.util.function.Supplier;

/**
 * 시스템 작업(부트스트랩·배치)을 전국 범위로 실행한다.
 * Runs system work (bootstrap, background jobs) with nationwide database scope.
 *
 * <p>Without a logged-in user the row-level security scope is empty, so system code must opt in
 * explicitly. Never use this for work done on behalf of a user.
 */
// req: ADR-004 §2.2 #1, ADR-007
public final class SystemScope {

    private static final ThreadLocal<Boolean> ACTIVE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private SystemScope() {
    }

    /**
     * 시스템 범위로 실행한다.
     * Runs the action with system scope.
     *
     * @param action work to run
     * @param <T>    result type
     * @return the result
     */
    // req: ADR-007
    public static <T> T run(Supplier<T> action) {
        boolean previous = ACTIVE.get();
        ACTIVE.set(Boolean.TRUE);
        try {
            return action.get();
        } finally {
            ACTIVE.set(previous);
        }
    }

    /**
     * 시스템 범위를 잠시 끄고 실행한다 (작업이 사용자 권한으로 읽을 때).
     * Runs the action without system scope, e.g. a job reading data as one user (their RLS applies).
     *
     * @param action work to run
     * @param <T>    result type
     * @return the result
     */
    // req: ADR-007, FR-PAR-004 (the bot reads as the linked parent)
    public static <T> T without(Supplier<T> action) {
        boolean previous = ACTIVE.get();
        ACTIVE.set(Boolean.FALSE);
        try {
            return action.get();
        } finally {
            ACTIVE.set(previous);
        }
    }

    /**
     * 현재 시스템 범위인지.
     * Tells whether system scope is active on this thread.
     *
     * @return {@code true} when active
     */
    public static boolean active() {
        return ACTIVE.get();
    }
}
