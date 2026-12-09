package kh.sms.communication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
 * 텔레그램 코드로 비밀번호 재설정.
 * Password reset by Telegram: the request looks the same for every username, the code reaches only the linked
 * chat, and the confirmation enforces 10 minutes, 5 tries, single use and logs out every device.
 */
// req: S6-T05, FR-AUTH-006, BR-058, API-AUTH-06, API-AUTH-07, TM-001
@SpringBootTest(properties = "app.telegram.per-chat-interval=1ms")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordResetIntegrationTest {

    private static final Pattern SIX = Pattern.compile("(\\d{6})");
    private static final String NEW_PASSWORD = "Brand-New-Pass-9";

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

    private TestAccounts data;
    private String linked;
    private long linkedId;
    private long chat;
    private String unlinked;

    @BeforeEach
    void setUp() {
        store.clear();
        telegram.reset();
        jdbc.sql("delete from jobs").update();
        // other tests leave messages in the shared outbox: they would use up the per-bot rate here
        jdbc.sql("update notifications set status = 'CANCELLED' where status = 'PENDING'").update();
        data = new TestAccounts(jdbc, passwords);
        linked = TestAccounts.unique("pw.linked");
        linkedId = data.user(linked, false, "PARENT", "SELF", null);
        chat = 700_000_000_000L + (System.nanoTime() % 1_000_000_000L);
        jdbc.sql("update users set telegram_chat_id = ?, telegram_linked_at = current_timestamp, "
                + "preferred_language = 'en' where id = ?").params(chat, linkedId).update();
        unlinked = TestAccounts.unique("pw.plain");
        data.user(unlinked, false, "PARENT", "SELF", null);
    }

    private ResultActions request(String username) throws Exception {
        return mvc.perform(post("/api/v1/auth/password-reset/request").with(csrf())
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\"}"));
    }

    private ResultActions confirm(String username, String code, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf())
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"code\":\"" + code + "\",\"newPassword\":\""
                        + password + "\"}"));
    }

    private String answerOf(String username) throws Exception {
        return request(username).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
    }

    /** Requests a code for the linked user and returns the 6 digits it got on Telegram. */
    private String codeByTelegram() throws Exception {
        answerOf(linked);
        worker.runPending();
        sender.runPending();
        List<String> texts = telegram.sent().stream().filter(m -> m.chatId() == chat).map(SentMessage::text).toList();
        assertThat(texts).isNotEmpty();
        Matcher m = SIX.matcher(texts.get(texts.size() - 1));
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void unknownUnlinkedAndLinkedAccountsGetTheSameAnswer() throws Exception {
        String known = answerOf(linked);
        assertThat(answerOf(unlinked)).isEqualTo(known);
        assertThat(answerOf("no.such.user." + System.nanoTime())).isEqualTo(known);
        assertThat(known).contains("If this account exists");
        worker.runPending();
        sender.runPending();
        // only the linked account got a message, to its own chat
        assertThat(telegram.sent()).extracting(SentMessage::chatId).containsExactly(chat);
        assertThat(telegram.sent().get(0).text()).contains("password reset code").contains("10 minutes");
        // only a hash is stored; the outbox row forgets the code once sent; the job result says nothing
        assertThat(jdbc.sql("select count(*) from notifications where user_id = ? and kind = 'PASSWORD_RESET_CODE' "
                + "and message is not null").param(linkedId).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(distinct result) from jobs "
                + "where job_type = 'PASSWORD_RESET_CODE'").query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void theCodeResetsThePasswordAndLogsOutEveryDevice() throws Exception {
        Cookie[] before = TestAccounts.cookies(mvc, linked);
        String code = codeByTelegram();
        confirm(linked, code, NEW_PASSWORD).andExpect(status().isNoContent());

        // the old session is gone; the old password no longer works; the new one does
        mvc.perform(get("/api/v1/me").cookie(before[0])).andExpect(status().isUnauthorized());
        assertThat(TestAccounts.login(mvc, linked, TestAccounts.PASSWORD).getResponse().getStatus()).isEqualTo(401);
        assertThat(TestAccounts.login(mvc, linked, NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from audit_logs where table_name = 'users' and record_id = ? "
                + "and action = 'PASSWORD_RESET'").param(linkedId).query(Long.class).single()).isEqualTo(1L);

        // used once
        confirm(linked, code, "Another-Pass-77").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_CODE"));
    }

    @Test
    void khmerDigitsAreAccepted() throws Exception {
        String code = codeByTelegram();
        StringBuilder km = new StringBuilder();
        code.chars().forEach(c -> km.append((char) ('០' + (c - '0'))));
        assertThat(KhmerDigits.toWestern(km.toString())).isEqualTo(code);
        confirm(linked, km.toString(), NEW_PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void fiveWrongTriesEndTheCode() throws Exception {
        String code = codeByTelegram();
        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 1; i <= 4; i++) {
            confirm(linked, wrong, NEW_PASSWORD).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVALID_CODE"));
        }
        // the 5th try uses the code up; the answer is the same as for a wrong code, so a guesser cannot tell
        // which usernames have a live code (security review F2)
        confirm(linked, wrong, NEW_PASSWORD).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_CODE"));
        // even the right code is refused now
        confirm(linked, code, NEW_PASSWORD).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_CODE"));
        assertThat(TestAccounts.login(mvc, linked, TestAccounts.PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void noMoreThanSixCodesADay() throws Exception {
        // six codes earlier today, none in the last hour: the hourly cap allows one, the daily cap does not
        for (int i = 0; i < 6; i++) {
            jdbc.sql("insert into verification_codes (user_id, purpose, code_hash, sent_to, expires_at, created_at, "
                    + "used_at) values (?, 'PASSWORD_RESET', 'x', ?, ?, ?, ?)")
                    .params(linkedId, Long.toString(chat), Timestamp.from(Instant.now().minusSeconds(7_000)),
                            Timestamp.from(Instant.now().minusSeconds(7_200 + i)),
                            Timestamp.from(Instant.now().minusSeconds(7_000))).update();
        }
        answerOf(linked);                 // the same answer as always (no account enumeration)
        worker.runPending();
        sender.runPending();
        assertThat(telegram.sent()).isEmpty();   // security review F3: at most 6 codes x 5 tries a day

        jdbc.sql("update verification_codes set created_at = ? where user_id = ? and purpose = 'PASSWORD_RESET'")
                .params(Timestamp.from(Instant.now().minus(java.time.Duration.ofDays(2))), linkedId).update();
        codeByTelegram();                 // a day later it works again
    }

    @Test
    void expiredAndReplacedCodesAreRefused() throws Exception {
        String first = codeByTelegram();
        String second = codeByTelegram();
        if (!first.equals(second)) {
            confirm(linked, first, NEW_PASSWORD).andExpect(status().isUnprocessableContent());
        }
        jdbc.sql("update verification_codes set expires_at = ? where user_id = ? and purpose = 'PASSWORD_RESET'")
                .params(Timestamp.from(Instant.now().minusSeconds(1)), linkedId).update();
        confirm(linked, second, NEW_PASSWORD).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_CODE"));
    }

    @Test
    void weakPasswordKeepsTheCodeAndUnknownUserGetsInvalidCode() throws Exception {
        String code = codeByTelegram();
        confirm(linked, code, "short").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WEAK_PASSWORD"));
        confirm("no.such.user", code, NEW_PASSWORD).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_CODE"));
        confirm(linked, code, NEW_PASSWORD).andExpect(status().isNoContent());
    }

    @Test
    void requestsAreRateLimited() throws Exception {
        for (int i = 0; i < 3; i++) {
            request(unlinked).andExpect(status().isAccepted());
        }
        request(unlinked).andExpect(status().isTooManyRequests());
        // at most three codes an hour reach one account, even from different addresses
        store.clear();
        for (int i = 0; i < 5; i++) {
            store.clear();
            request(linked).andExpect(status().isAccepted());
        }
        worker.runPending();
        // three codes to one chat: the 1 ms per-chat gap may hold one back until the next round
        for (int i = 0; i < 5; i++) {
            sender.runPending();
            Thread.sleep(5);
        }
        assertThat(telegram.sent().stream().filter(m -> m.chatId() == chat)).hasSize(3);
    }
}
