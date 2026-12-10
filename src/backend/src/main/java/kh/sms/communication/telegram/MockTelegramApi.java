package kh.sms.communication.telegram;

import io.swagger.v3.oas.annotations.Hidden;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 모의 텔레그램 Bot API (개발·CI·부하 시험 전용, 운영 금지).
 * Mock Telegram Bot API for development, CI, E2E and load tests — never on production (ADR-010).
 *
 * <p>Answers {@code sendMessage} and {@code setWebhook} like Telegram and keeps the last messages in memory, so
 * E2E tests can read what a parent would have received ({@code GET /mock-telegram/messages?chatId=}). It can
 * answer 429 ({@code tooManyEvery}) and 403 for chats marked as blocked, to test the sender. Exists only when
 * {@code app.telegram.mock.enabled=true} (local profile, CI); otherwise the paths answer 404.
 */
// req: ADR-010 (mock Bot API), TEST-PLAN §6 (Telegram fan-out), S6-T03
@Hidden
@RestController
@RequestMapping("/mock-telegram")
@ConditionalOnProperty(name = "app.telegram.mock.enabled", havingValue = "true")
public class MockTelegramApi {

    /**
     * 받은 메시지.
     * A message the mock received.
     *
     * @param chatId chat
     * @param text   text
     * @param at     when
     */
    public record Received(long chatId, String text, Instant at) {
    }

    /** Profiles the mock may run in (RA-6-06). */
    static final String ALLOWED_PROFILES = "local | test";

    private final TelegramProperties properties;
    private final Deque<Received> messages = new ArrayDeque<>();
    private final Set<Long> blocked = ConcurrentHashMap.newKeySet();
    private final AtomicLong calls = new AtomicLong();

    /**
     * 생성자.
     * Creates the mock.
     *
     * @param properties  settings (how many to keep, 429 rate)
     * @param environment active profiles: the mock refuses to start outside {@code local} / {@code test}
     * @throws IllegalStateException when switched on outside the local and test profiles (RA-6-06): an unprotected
     *                               endpoint that lists messages must never run on a server by a configuration slip
     */
    // req: RA-6-06, ADR-010
    public MockTelegramApi(TelegramProperties properties, Environment environment) {
        if (!environment.matchesProfiles(ALLOWED_PROFILES)) {
            throw new IllegalStateException("app.telegram.mock.enabled is only allowed with the local or test "
                    + "profile (active: " + String.join(",", environment.getActiveProfiles()) + ")");
        }
        this.properties = properties;
    }

    /**
     * Bot API 메서드 (sendMessage, setWebhook …).
     * A Bot API method call.
     *
     * @param token  bot token (any non-empty value)
     * @param method method name
     * @param body   request JSON
     * @return Telegram-style answer
     */
    @PostMapping("/bot{token}/{method}")
    public ResponseEntity<Map<String, Object>> call(@PathVariable String token, @PathVariable String method,
            @RequestBody(required = false) Map<String, Object> body) {
        if (!"sendMessage".equals(method)) {
            return ResponseEntity.ok(Map.of("ok", true, "result", true));
        }
        long n = calls.incrementAndGet();
        int every = properties.mock().tooManyEvery();
        if (every > 0 && n % every == 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("ok", false, "error_code", 429,
                    "description", "Too Many Requests: retry after 1", "parameters", Map.of("retry_after", 1)));
        }
        Object chat = body == null ? null : body.get("chat_id");
        if (!(chat instanceof Number number)) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error_code", 400,
                    "description", "Bad Request: chat_id is empty"));
        }
        long chatId = number.longValue();
        if (blocked.contains(chatId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("ok", false, "error_code", 403,
                    "description", "Forbidden: bot was blocked by the user"));
        }
        synchronized (messages) {
            messages.addLast(new Received(chatId, String.valueOf(body.get("text")), Instant.now()));
            while (messages.size() > Math.max(1, properties.mock().keep())) {
                messages.removeFirst();
            }
        }
        return ResponseEntity.ok(Map.of("ok", true, "result", Map.of("message_id", n, "chat", Map.of("id", chatId))));
    }

    /**
     * 받은 메시지 (가장 오래된 것부터).
     * Messages received, oldest first.
     *
     * @param chatId only this chat (optional)
     * @return the messages and the total number of sendMessage calls
     */
    @GetMapping("/messages")
    public Map<String, Object> messages(@RequestParam(required = false) Long chatId) {
        List<Received> list;
        synchronized (messages) {
            list = messages.stream().filter(m -> chatId == null || m.chatId() == chatId).toList();
        }
        return Map.of("items", list, "calls", calls.get());
    }

    /**
     * 받은 메시지를 지운다.
     * Forgets all received messages and the call count.
     */
    @DeleteMapping("/messages")
    public void clear() {
        synchronized (messages) {
            messages.clear();
        }
        calls.set(0);
    }

    /**
     * 이 대화를 "봇 차단"으로 표시한다 (403 시험).
     * Marks a chat as having blocked the bot (answers 403 from now on).
     *
     * @param chatId chat
     */
    @PutMapping("/blocked/{chatId}")
    public void block(@PathVariable long chatId) {
        blocked.add(chatId);
    }
}
