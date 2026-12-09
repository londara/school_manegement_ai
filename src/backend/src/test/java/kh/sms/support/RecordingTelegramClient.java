package kh.sms.support;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import kh.sms.communication.telegram.TelegramClient;
import kh.sms.communication.telegram.TelegramProperties;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 테스트용 텔레그램 클라이언트: 보낸 메시지를 기록한다.
 * Telegram client for the test profile: records what would be sent; answers can be scripted.
 *
 * <p>Tests read {@link #sent()} to see what a parent would have received. {@link #answerNext} queues answers
 * (429, blocked, failures) for the next sends; without one every send succeeds.
 */
// req: S6-T03, ADR-010
@Component
@Primary
@Profile("test")
public class RecordingTelegramClient implements TelegramClient {

    /**
     * 보낸 메시지.
     * A message that was sent.
     *
     * @param bot    bot number
     * @param chatId chat
     * @param text   text
     */
    public record SentMessage(int bot, long chatId, String text) {
    }

    private final List<SentMessage> sent = new ArrayList<>();
    private final Deque<SendResult> answers = new ArrayDeque<>();
    private final List<String> webhooks = new ArrayList<>();

    @Override
    public synchronized SendResult send(TelegramProperties.Bot bot, long chatId, String text) {
        SendResult answer = answers.isEmpty() ? new Sent() : answers.removeFirst();
        if (answer instanceof Sent) {
            sent.add(new SentMessage(bot.id(), chatId, text));
        }
        return answer;
    }

    @Override
    public synchronized SendResult setWebhook(TelegramProperties.Bot bot, String url) {
        webhooks.add(url);
        return new Sent();
    }

    /**
     * 다음 보내기들의 답을 정한다.
     * Scripts the answers of the next sends, in order.
     *
     * @param results answers
     */
    public synchronized void answerNext(SendResult... results) {
        answers.addAll(List.of(results));
    }

    /**
     * 보낸 메시지 (보낸 순서).
     * Messages sent so far, in order.
     *
     * @return a copy
     */
    public synchronized List<SentMessage> sent() {
        return List.copyOf(sent);
    }

    /**
     * 등록한 웹훅 주소.
     * Webhook URLs registered so far.
     *
     * @return a copy
     */
    public synchronized List<String> webhooks() {
        return List.copyOf(webhooks);
    }

    /**
     * 기록과 예정된 답을 지운다.
     * Forgets sent messages and scripted answers.
     */
    public synchronized void reset() {
        sent.clear();
        answers.clear();
        webhooks.clear();
    }
}
