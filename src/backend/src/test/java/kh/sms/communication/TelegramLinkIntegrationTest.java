package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import kh.sms.communication.telegram.TelegramSender;
import kh.sms.jobs.JobWorker;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.RecordingTelegramClient;
import kh.sms.support.RecordingTelegramClient.SentMessage;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 텔레그램 연결: 코드 발급, 웹훅, 봇 답장, 연결 해제.
 * Telegram linking end to end: link codes (user, school), the webhook (secret, replay, private text only), the bot's
 * answers, wrong / expired / reused codes, one chat per user, unlinking.
 */
// req: S6-T04, FR-PAR-001, API-COM-06/07/08, ADR-006 #8/9, TM-003, UC-006 E-1/E-2, TC-006-01/02
@SpringBootTest(properties = "app.telegram.per-chat-interval=1ms")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TelegramLinkIntegrationTest {

    private static final String SECRET = "test-webhook-secret";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private JobWorker worker;
    @Autowired
    private TelegramSender sender;
    @Autowired
    private RecordingTelegramClient telegram;
    @Autowired
    private io.micrometer.core.instrument.MeterRegistry meters;

    private TestAccounts data;
    private long schoolA;
    private long guardian;
    private long parentId;
    private String parentName;
    private Cookie parent;
    private Cookie directorA;
    private Cookie directorB;
    private long updateId = System.nanoTime();

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        telegram.reset();
        jdbc.sql("delete from jobs").update();
        jdbc.sql("delete from telegram_seen_updates").update();
        data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        schoolA = data.school(district);
        long schoolB = data.school(district);
        directorA = TestAccounts.cookies(mvc, name(data, "SCHOOL_DIRECTOR", schoolA))[0];
        directorB = TestAccounts.cookies(mvc, name(data, "SCHOOL_DIRECTOR", schoolB))[0];
        parentName = TestAccounts.unique("tg.parent");
        parentId = data.user(parentName, false, "PARENT", "SELF", null);
        parent = TestAccounts.cookies(mvc, parentName)[0];
        String code = TestAccounts.unique("TG").replace(".", "");
        jdbc.sql("insert into students (student_code, school_id, name_kh, gender, date_of_birth) "
                + "values (?, ?, 'កូន', 'F', date '2015-01-01')").params(code, schoolA).update();
        jdbc.sql("insert into guardians (name_kh, registered_school_id, user_id) values (?, ?, ?)")
                .params(parentName, schoolA, parentId).update();
        guardian = jdbc.sql("select id from guardians where user_id = ?").param(parentId).query(Long.class).single();
        jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) "
                + "select id, ?, 'MOTHER', true from students where student_code = ?").params(guardian, code).update();
    }

    private static String name(TestAccounts data, String role, long school) {
        String n = TestAccounts.unique("tg." + role.toLowerCase());
        data.user(n, false, role, "SCHOOL", school);
        return n;
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            Cookie who) throws Exception {
        return mvc.perform(request.with(csrf()).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en"));
    }

    private String newCode(Cookie who) throws Exception {
        String body = send(post("/api/v1/me/telegram/link-code"), who).andExpect(status().isCreated())
                .andExpect(jsonPath("$.botUsername").value("sms_test_bot"))
                .andReturn().getResponse().getContentAsString();
        String code = JsonPath.read(body, "$.code");
        assertThat(code).matches("\\d{8}");   // 10^8 codes: guessing is hopeless (review M1/F1)
        assertThat((String) JsonPath.read(body, "$.link")).isEqualTo("https://t.me/sms_test_bot?start=" + code);
        return code;
    }

    /** Telegram posts an update (no login, no CSRF token: only the secret header). */
    private ResultActions webhook(String secret, long update, long chat, String chatType, String text) throws Exception {
        String json = "{\"update_id\":" + update + ",\"message\":{\"message_id\":1,\"chat\":{\"id\":" + chat
                + ",\"type\":\"" + chatType + "\"},\"from\":{\"id\":" + chat + ",\"language_code\":\"en\"}"
                + (text == null ? "" : ",\"text\":\"" + text + "\"") + "}}";
        var request = post("/api/v1/integrations/telegram/webhook/1").contentType(MediaType.APPLICATION_JSON).content(json);
        if (secret != null) {
            request.header("X-Telegram-Bot-Api-Secret-Token", secret);
        }
        return mvc.perform(request);
    }

    /** A chat sends a text; the job and the sender run; returns what the chat received. */
    private List<String> chatSends(long chat, String text) throws Exception {
        webhook(SECRET, ++updateId, chat, "private", text).andExpect(status().isOk());
        worker.runPending();
        sender.runPending();
        return telegram.sent().stream().filter(m -> m.chatId() == chat).map(SentMessage::text).toList();
    }

    private Long chatOf(long userId) {
        return jdbc.sql("select telegram_chat_id from users where id = ?").param(userId).query(Long.class)
                .optional().orElse(null);
    }

    @Test
    void aParentLinksTelegramWithACodeFromTheProfile() throws Exception {
        send(get("/api/v1/me/telegram"), parent).andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(false));
        String code = newCode(parent);

        List<String> received = chatSends(5551, "/start " + code);

        assertThat(chatOf(parentId)).isEqualTo(5551L);
        // the parent's language is Khmer; the answer names the account
        assertThat(received).singleElement().asString().contains("Test " + parentName).contains("ភ្ជាប់");
        send(get("/api/v1/me/telegram"), parent).andExpect(jsonPath("$.linked").value(true));
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'users' and record_id = ? "
                + "and new_data like '%LINKED%'").param(parentId).query(Long.class).single()).isEqualTo(1);
        // the code is used once (TC-006: reused code)
        assertThat(chatSends(5551, code)).last().asString().contains("លេខកូដមិនត្រឹមត្រូវ");
    }

    @Test
    void khmerDigitsWorkAndAnExpiredOrReplacedCodeDoesNot() throws Exception {
        String old = newCode(parent);
        String code = newCode(parent);           // replaces the first one
        assertThat(chatSends(5552, old)).last().asString().contains("លេខកូដមិនត្រឹមត្រូវ");

        jdbc.sql("update verification_codes set expires_at = current_timestamp - interval '1' minute "
                + "where user_id = ? and used_at is null").param(parentId).update();
        assertThat(chatSends(5552, code)).last().asString().contains("លេខកូដមិនត្រឹមត្រូវ");   // TC-006-02
        assertThat(chatOf(parentId)).isNull();

        String fresh = newCode(parent);
        chatSends(5552, KhmerDigits.toKhmer(fresh));
        assertThat(chatOf(parentId)).isEqualTo(5552L);
    }

    @Test
    void fiveWrongCodesFromOneChatStopItForAWhile() throws Exception {
        String code = newCode(parent);
        for (int i = 0; i < 5; i++) {
            chatSends(5553, "00000000".equals(code) ? "11111111" : "00000000");
        }
        assertThat(chatSends(5553, code)).last().asString().contains("ច្រើនដងពេក");   // CODE_ATTEMPTS_EXCEEDED
        assertThat(chatOf(parentId)).isNull();
    }

    @Test
    void manyChatsGuessingPauseLinkingForTheWholeBot() throws Exception {
        String code = newCode(parent);
        // one wrong code is counted per bot, whatever the chat (review M1/F1: new chats are free to make)
        chatSends(5560, "00000000".equals(code) ? "11111111" : "00000000");
        assertThat(store.get("rl:tg:link:wrong:1")).contains("1");

        // at the hourly cap even the right code from a new chat is refused, and nothing is linked
        store.put("rl:tg:link:wrong:1", "300", Duration.ofHours(1));
        double paused = meters.counter("sms.telegram.link.paused", "bot", "1").count();
        assertThat(chatSends(5561, code)).last().asString().contains("ច្រើនដងពេក");   // CODE_ATTEMPTS_EXCEEDED
        // SEC-08: the pause is counted for the operators' alert
        assertThat(meters.counter("sms.telegram.link.paused", "bot", "1").count()).isGreaterThan(paused);
        assertThat(chatOf(parentId)).isNull();

        store.clear();                       // the hour is over
        chatSends(5561, code);
        assertThat(chatOf(parentId)).isEqualTo(5561L);
    }

    @Test
    void linkingAnotherChatMovesTheLinkAndWarnsTheOldChat() throws Exception {
        chatSends(5562, newCode(parent));
        assertThat(chatOf(parentId)).isEqualTo(5562L);
        int before = telegram.sent().size();

        chatSends(5563, newCode(parent));

        assertThat(chatOf(parentId)).isEqualTo(5563L);
        // the old chat is told at once, in the parent's language (review M1: no silent take-over)
        assertThat(telegram.sent().subList(before, telegram.sent().size()))
                .filteredOn(m -> m.chatId() == 5562).singleElement().extracting(SentMessage::text).asString()
                .contains("Telegram ផ្សេង");
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'users' and record_id = ? "
                + "and new_data like '%REPLACED%'").param(parentId).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void theSchoolMustAskToReplaceAParentsTelegram() throws Exception {
        chatSends(5564, newCode(parent));
        String path = "/api/v1/guardians/" + guardian + "/telegram-link-code";

        // a staff code would move the parent's link: refused unless the staff member says so (review F4)
        send(post(path), directorA).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TELEGRAM_ALREADY_LINKED"));
        String body = send(post(path).param("replace", "true"), directorA).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(jdbc.sql("select count(*) from audit_logs where action = 'TELEGRAM_LINK_CODE' and record_id = ? "
                + "and new_data like '%replace%true%'").param(parentId).query(Long.class).single()).isEqualTo(1);

        chatSends(5565, JsonPath.read(body, "$.code"));
        assertThat(chatOf(parentId)).isEqualTo(5565L);
        assertThat(telegram.sent()).filteredOn(m -> m.chatId() == 5564).last().extracting(SentMessage::text)
                .asString().contains("Telegram ផ្សេង");
    }

    @Test
    void aChatLinkedToSomeoneElseIsRefused() throws Exception {
        String otherName = TestAccounts.unique("tg.other");
        long other = data.user(otherName, false, "PARENT", "SELF", null);
        jdbc.sql("update users set telegram_chat_id = 5554 where id = ?").param(other).update();

        assertThat(chatSends(5554, newCode(parent))).last().asString().contains("អ្នកប្រើម្នាក់ទៀត");   // UC-006 E-2
        assertThat(chatOf(parentId)).isNull();
        assertThat(chatOf(other)).isEqualTo(5554L);
    }

    // req: NFR-SEC-CHANNEL (Telegram webhook secret)
    @Test
    void theWebhookNeedsTheSecretAndHandlesEachUpdateOnce() throws Exception {
        webhook(null, 1, 5555, "private", "hi").andExpect(status().isUnauthorized());
        webhook("wrong", 1, 5555, "private", "hi").andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/integrations/telegram/webhook/9").header("X-Telegram-Bot-Api-Secret-Token", SECRET)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        // groups, messages without text and junk are ignored (200 so Telegram does not resend them)
        webhook(SECRET, 2, -5555, "group", "12345678").andExpect(status().isOk());
        webhook(SECRET, 3, 5555, "private", null).andExpect(status().isOk());
        mvc.perform(post("/api/v1/integrations/telegram/webhook/1").header("X-Telegram-Bot-Api-Secret-Token", SECRET)
                .contentType(MediaType.APPLICATION_JSON).content("not json")).andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from jobs").query(Long.class).single()).isZero();

        // a text in a private chat: one job, also when Telegram sends the same update again
        webhook(SECRET, 4, 5555, "private", "hello").andExpect(status().isOk());
        webhook(SECRET, 4, 5555, "private", "hello").andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from jobs").query(Long.class).single()).isEqualTo(1);
        // CX-3-04: the database is the record, so a resend after Redis lost its keys is still handled once
        store.clear();
        webhook(SECRET, 4, 5555, "private", "hello").andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from jobs").query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from telegram_seen_updates where bot = 1 and update_id = 4")
                .query(Long.class).single()).isEqualTo(1);
        worker.runPending();
        sender.runPending();
        assertThat(telegram.sent()).singleElement().extracting(SentMessage::text).asString().contains("លេខកូដ ៨ ខ្ទង់");
    }

    @Test
    void theSchoolGivesACodeForAParentLoginOnlyInsideItsScope() throws Exception {
        String body = send(post("/api/v1/guardians/" + guardian + "/telegram-link-code"), directorA)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String code = JsonPath.read(body, "$.code");
        send(post("/api/v1/guardians/" + guardian + "/telegram-link-code"), directorB).andExpect(status().isNotFound());
        send(post("/api/v1/guardians/" + guardian + "/telegram-link-code"), parent).andExpect(status().isForbidden());   // no staff permission at all
        jdbc.sql("insert into guardians (name_kh, registered_school_id) values ('no-login', ?)").param(schoolA).update();
        long noLogin = jdbc.sql("select max(id) from guardians where name_kh = 'no-login'").query(Long.class).single();
        send(post("/api/v1/guardians/" + noLogin + "/telegram-link-code"), directorA).andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from audit_logs where action = 'TELEGRAM_LINK_CODE' and record_id = ?")
                .param(parentId).query(Long.class).single()).isEqualTo(1);

        chatSends(5556, code);
        assertThat(chatOf(parentId)).isEqualTo(5556L);
    }

    @Test
    void unlinkingStopsMessages() throws Exception {
        send(delete("/api/v1/me/telegram"), parent).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TELEGRAM_NOT_LINKED"));
        chatSends(5557, newCode(parent));
        assertThat(chatOf(parentId)).isEqualTo(5557L);

        send(delete("/api/v1/me/telegram"), parent).andExpect(status().isNoContent());

        assertThat(chatOf(parentId)).isNull();
        send(get("/api/v1/me/telegram"), parent).andExpect(jsonPath("$.linked").value(false));
        // a new link after unlinking works
        chatSends(5557, newCode(parent));
        assertThat(chatOf(parentId)).isEqualTo(5557L);
    }
}
