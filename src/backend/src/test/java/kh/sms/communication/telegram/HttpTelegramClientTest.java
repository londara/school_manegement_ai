package kh.sms.communication.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실제 HTTP 로 모의 Bot API 를 호출한다 (성공, 429, 403, 네트워크 오류).
 * The HTTP client against the mock Bot API over real HTTP: sent, 429 with retry_after, 403 blocked, network error.
 */
// req: S6-T03, ADR-010
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.telegram.mock.too-many-every=0")
@ActiveProfiles("test")
class HttpTelegramClientTest {

    @LocalServerPort
    private int port;
    @Autowired
    private JsonMapper json;

    private final TelegramProperties.Bot bot = new TelegramProperties.Bot(1, "test-token", "sms_test_bot", "s");
    private HttpTelegramClient client;
    private RestClient mock;

    private TelegramProperties properties(String base) {
        return new TelegramProperties(base, List.of(bot), false, 25, Duration.ofSeconds(1), 16, 50,
                Duration.ofMinutes(2), 6, Duration.ofSeconds(15), Duration.ofMinutes(30), Duration.ofSeconds(5),
                Duration.ofMillis(500), new TelegramProperties.Mock(true, 0, 100));
    }

    @BeforeEach
    void setUp() {
        String base = "http://localhost:" + port + "/mock-telegram";
        client = new HttpTelegramClient(properties(base), json);
        mock = RestClient.create(base);
        mock.delete().uri("/messages").retrieve().toBodilessEntity();
    }

    @Test
    void sendsAMessageTheMockReceives() {
        assertThat(client.send(bot, 5001, "សួស្តី ១២")).isInstanceOf(TelegramClient.Sent.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> received = mock.get().uri("/messages?chatId=5001").retrieve().body(Map.class);
        assertThat(received.get("items").toString()).contains("សួស្តី ១២");
        assertThat(client.setWebhook(bot, "https://example.test/hook")).isInstanceOf(TelegramClient.Sent.class);
    }

    @Test
    void aBlockedChatIsReportedAsBlocked() {
        mock.put().uri("/blocked/5002").retrieve().toBodilessEntity();

        assertThat(client.send(bot, 5002, "x")).isInstanceOf(TelegramClient.Blocked.class);
    }

    @Test
    void aBotWithoutTokenAndANetworkErrorAreTemporaryFailures() {
        assertThat(client.send(new TelegramProperties.Bot(1, null, null, null), 1, "x"))
                .isInstanceOf(TelegramClient.Failed.class);
        HttpTelegramClient nowhere = new HttpTelegramClient(properties("http://127.0.0.1:1"), json);
        TelegramClient.SendResult result = nowhere.send(bot, 1, "x");
        assertThat(result).isInstanceOf(TelegramClient.Failed.class);
        assertThat(((TelegramClient.Failed) result).reason()).doesNotContain("test-token");
    }

    @Test
    void interpretsTelegramAnswers() {
        assertThat(client.interpret(429, """
                {"ok":false,"error_code":429,"description":"Too Many Requests: retry after 7","parameters":{"retry_after":7}}"""))
                .isEqualTo(new TelegramClient.RetryAfter(Duration.ofSeconds(7)));
        assertThat(client.interpret(400, """
                {"ok":false,"error_code":400,"description":"Bad Request: chat not found"}"""))
                .isInstanceOf(TelegramClient.Blocked.class);
        assertThat(client.interpret(400, """
                {"ok":false,"error_code":400,"description":"Bad Request: message is too long"}"""))
                .isInstanceOf(TelegramClient.Rejected.class);
        assertThat(client.interpret(502, "<html>Bad Gateway</html>")).isInstanceOf(TelegramClient.Failed.class);
        assertThat(client.interpret(200, "{\"ok\":true}")).isInstanceOf(TelegramClient.Sent.class);
    }
}
