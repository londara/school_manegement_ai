package kh.sms.communication.telegram;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTPS 로 Bot API 를 호출한다.
 * Calls the Bot API over HTTPS with the JDK HTTP client.
 *
 * <p>The token is part of the URL ({@code /bot<token>/sendMessage}), so neither the URL nor an exception message
 * that may contain it is ever logged or stored; {@code last_error} gets only the status and Telegram's
 * description.
 */
// req: ADR-006 #10, ADR-010, NFR-SEC-CHANNEL
@Component
public class HttpTelegramClient implements TelegramClient {

    private static final int MAX_REASON = 150;

    private final TelegramProperties properties;
    private final JsonMapper json;
    private final HttpClient http;

    /**
     * 생성자.
     * Creates the client.
     *
     * @param properties settings (address, timeout)
     * @param json       JSON mapper
     */
    public HttpTelegramClient(TelegramProperties properties, JsonMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public SendResult send(TelegramProperties.Bot bot, long chatId, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("text", text);
        body.put("link_preview_options", Map.of("is_disabled", true));
        return call(bot, "sendMessage", body);
    }

    @Override
    public SendResult setWebhook(TelegramProperties.Bot bot, String url) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", url);
        body.put("secret_token", bot.webhookSecret());
        body.put("allowed_updates", java.util.List.of("message"));
        body.put("drop_pending_updates", false);
        return call(bot, "setWebhook", body);
    }

    private SendResult call(TelegramProperties.Bot bot, String method, Map<String, Object> body) {
        if (!bot.configured()) {
            return new Failed("bot " + bot.id() + " has no token");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.apiBaseUrl() + "/bot" + bot.token() + "/" + method))
                .timeout(properties.timeout())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // the exception text may contain the URL (and so the token): keep only its type
            return new Failed("network: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Failed("interrupted");
        }
        return interpret(response.statusCode(), response.body());
    }

    /**
     * Bot API 응답을 결과로 바꾼다.
     * Turns a Bot API answer into a result.
     *
     * @param status HTTP status
     * @param body   response body (JSON, may be anything on proxy errors)
     * @return the result
     */
    // req: ADR-010 (429 retry_after, 403 blocked)
    SendResult interpret(int status, String body) {
        JsonNode node = parse(body);
        String description = node == null ? "" : node.path("description").asString("");
        if (status == 200 && node != null && node.path("ok").asBoolean(false)) {
            return new Sent();
        }
        String reason = shorten(status + " " + description);
        if (status == 429) {
            long seconds = node == null ? 0 : node.path("parameters").path("retry_after").asLong(0);
            return new RetryAfter(Duration.ofSeconds(Math.max(1, seconds)));
        }
        if (status == 403 || (status == 400 && description.toLowerCase(java.util.Locale.ROOT).contains("chat not found"))) {
            return new Blocked(reason);
        }
        if (status >= 500 || status == 408 || status == 0) {
            return new Failed(reason);
        }
        return new Rejected(reason);
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String shorten(String s) {
        String trimmed = s.strip();
        return trimmed.length() <= MAX_REASON ? trimmed : trimmed.substring(0, MAX_REASON);
    }
}
