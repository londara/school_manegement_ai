package kh.sms.communication.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import kh.sms.communication.application.TelegramBotService;
import kh.sms.communication.application.TelegramUpdateJob;
import kh.sms.communication.telegram.TelegramProperties;
import kh.sms.jobs.JobQueue;
import kh.sms.shared.db.SystemScope;
import kh.sms.shared.redis.FastStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 텔레그램 웹훅 (API-COM-08).
 * Telegram webhook: Telegram posts each update of a bot here.
 *
 * <p>Checks the secret header in constant time (a wrong or missing secret → 401, nothing done), ignores anything
 * but text messages in private chats, ignores an update ID it has already seen (replay), queues a job and
 * answers at once (≤ 1 s, API-COM-08). The ingress also allows only Telegram's address ranges (ADR-006 #8).
 * No login and no CSRF token: the secret is the authentication.
 */
// req: API-COM-08, NFR-SEC-CHANNEL, ADR-006 #8, TM-003
@Tag(name = "18 Telegram", description = "Telegram bot webhook (secret header; for Telegram only)")
@RestController
public class TelegramWebhookController {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramWebhookController.class);
    private static final String SECRET_HEADER = "X-Telegram-Bot-Api-Secret-Token";
    private static final int MAX_TEXT = 64;

    private final TelegramProperties telegram;
    private final JobQueue jobs;
    private final FastStore store;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param telegram  bot settings
     * @param jobs      job queue
     * @param store     seen update IDs
     * @param json      JSON mapper
     * @param txManager transaction manager
     */
    public TelegramWebhookController(TelegramProperties telegram, JobQueue jobs, FastStore store, JsonMapper json,
            PlatformTransactionManager txManager) {
        this.telegram = telegram;
        this.jobs = jobs;
        this.store = store;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * 봇 업데이트 하나.
     * One update of bot {@code bot}.
     *
     * @param bot    bot number (part of the URL registered with setWebhook)
     * @param secret secret header
     * @param body   update JSON
     * @return 200 (also for updates the bot ignores, so Telegram does not resend them); 401 for a wrong secret
     */
    // req: API-COM-08
    @PostMapping("/api/v1/integrations/telegram/webhook/{bot}")
    public ResponseEntity<Void> update(@PathVariable int bot,
            @RequestHeader(value = SECRET_HEADER, required = false) String secret,
            @RequestBody(required = false) String body) {
        TelegramProperties.Bot config = telegram.bot(bot).orElse(null);
        if (config == null || !matches(config.webhookSecret(), secret)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        TelegramBotService.Update update = parse(bot, body);
        if (update == null) {
            return ResponseEntity.ok().build();
        }
        // Telegram resends an update until it gets 200: each update ID is handled once (24 h)
        String seen = "tg:update:" + bot + ":" + update.updateId();
        if (!store.putIfAbsent(seen, "1", Duration.ofHours(24))) {
            return ResponseEntity.ok().build();
        }
        try {
            SystemScope.run(() -> tx.execute(s -> jobs.enqueueAt(TelegramUpdateJob.TYPE, null, update, null)));
        } catch (RuntimeException e) {
            // not queued (database down): forget the ID, so Telegram's resend is handled (code review minor 5)
            store.delete(seen);
            throw e;
        }
        return ResponseEntity.ok().build();
    }

    private TelegramBotService.Update parse(int bot, String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (RuntimeException e) {
            LOG.warn("Telegram webhook: update that is not JSON ignored");
            return null;
        }
        JsonNode message = root.path("message");
        long updateId = root.path("update_id").asLong(-1);
        if (updateId < 0 || message.isMissingNode() || !"private".equals(message.path("chat").path("type").asString(""))
                || !message.path("text").isString()) {
            return null;   // groups, channels, photos, edits …: the bot only talks in private chats
        }
        String text = message.path("text").asString("");
        if (text.length() > MAX_TEXT) {
            text = text.substring(0, MAX_TEXT);
        }
        return new TelegramBotService.Update(bot, updateId, message.path("chat").path("id").asLong(), text);
    }

    /** Constant-time compare; a bot without a secret accepts nothing. */
    private static boolean matches(String expected, String given) {
        if (expected == null || expected.isBlank() || given == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }
}
