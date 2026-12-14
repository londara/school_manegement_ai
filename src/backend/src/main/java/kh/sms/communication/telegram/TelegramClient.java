package kh.sms.communication.telegram;

import java.time.Duration;

/**
 * 텔레그램 Bot API 클라이언트.
 * Calls the Telegram Bot API.
 *
 * <p>Never throws for Telegram's answers: every outcome is a {@link SendResult} the sender acts on. Implementations
 * never log the token (it is part of the URL) nor the message text (personal data).
 */
// req: ADR-006 #10, ADR-010, NFR-COMPAT-03 (plain Bot API messages, shown by the official Telegram apps)
public interface TelegramClient {

    /**
     * 메시지 한 통을 보낸다.
     * Sends one plain-text message.
     *
     * @param bot    the sending bot
     * @param chatId recipient chat
     * @param text   message text (plain, no markup)
     * @return what happened
     */
    SendResult send(TelegramProperties.Bot bot, long chatId, String text);

    /**
     * 웹훅 주소를 등록한다 (배포 후 한 번).
     * Registers the webhook URL and its secret with Telegram (once after a deployment).
     *
     * @param bot the bot
     * @param url public HTTPS address of {@code /api/v1/integrations/telegram/webhook/{bot}}
     * @return what happened
     */
    SendResult setWebhook(TelegramProperties.Bot bot, String url);

    /**
     * 보내기 결과.
     * The outcome of one call.
     */
    sealed interface SendResult {
    }

    /**
     * 텔레그램에 전달됨.
     * Delivered to Telegram.
     */
    record Sent() implements SendResult {
    }

    /**
     * 너무 많이 보냄 (429): 기다렸다가 다시.
     * Too many requests (429): try again after {@code delay}.
     *
     * @param delay Telegram's {@code retry_after}
     */
    record RetryAfter(Duration delay) implements SendResult {
    }

    /**
     * 사용자가 봇을 막았거나 대화가 없음 (403 / 400 chat not found): 다시 보내도 소용없다.
     * The user blocked the bot or the chat does not exist (403, 400 "chat not found"): never retry; unlink.
     *
     * @param reason Telegram's description (no personal data)
     */
    record Blocked(String reason) implements SendResult {
    }

    /**
     * 일시적 실패 (5xx, 시간 초과, 연결 오류): 나중에 다시.
     * Temporary failure (5xx, timeout, network): retry with back-off.
     *
     * @param reason short reason for {@code last_error}
     */
    record Failed(String reason) implements SendResult {
    }

    /**
     * 영구 실패 (다른 4xx: 잘못된 요청): 다시 보내도 같다.
     * Permanent failure (other 4xx, e.g. a bad request): retrying gives the same answer.
     *
     * @param reason short reason for {@code last_error}
     */
    record Rejected(String reason) implements SendResult {
    }
}
