package kh.sms.communication.notify;

/**
 * 메시지 종류와 우선순위.
 * Kinds of outgoing messages and their priority (lower is sent first).
 *
 * <p>Priority order (ADR-007 #6, API §9.17): interactive answers (bot replies, reset codes — the user is waiting)
 * before absence alerts before "results ready" before announcements.
 */
// req: ADR-007 #6, ADR-010, FR-ATT-007, FR-PAR-005, FR-COM-001, FR-AUTH-006
public enum MessageKind {

    /** Answer to a message sent to the bot. */
    BOT_REPLY(0, false),
    /** Password reset code (FR-AUTH-006); the text is cleared once sent. */
    PASSWORD_RESET_CODE(0, true),
    /** "Your Telegram is now linked". */
    TELEGRAM_LINKED(0, false),
    /** A child was absent today (FR-ATT-007). */
    ABSENCE_ALERT(1, false),
    /** New results are published (FR-PAR-005). */
    RESULTS_READY(2, false),
    /** An announcement (FR-COM-001). */
    ANNOUNCEMENT(3, false);

    private final int priority;
    private final boolean secret;

    MessageKind(int priority, boolean secret) {
        this.priority = priority;
        this.secret = secret;
    }

    /**
     * 우선순위 (0 이 가장 먼저).
     * Send priority (0 first).
     *
     * @return the priority
     */
    public int priority() {
        return priority;
    }

    /**
     * 비밀(코드)을 담는지: 보낸 뒤 문구를 지운다.
     * Tells whether the text holds a secret (a code): it is cleared once sent or given up.
     *
     * @return {@code true} for secret texts
     */
    public boolean secret() {
        return secret;
    }
}
