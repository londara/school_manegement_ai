package kh.sms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import kh.sms.audit.application.AuditViewService;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.redis.InMemoryFastStore;
import kh.sms.support.TestAccounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 감사 로그 조회: 교장은 자기 학교만, 개인정보 마스킹, 사용자 검색은 31일 이내.
 * Audit views: a director sees only their own school's records, personal data is masked, and the user search is
 * limited to 31 days.
 */
// req: S7-T09, API-AUD-01, API-AUD-02, NFR-SEC-PII
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditViewIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;

    private long schoolA;
    private long schoolB;
    private long recordId;
    private long editor;
    private Cookie directorA;
    private Cookie directorB;
    private Cookie admin;
    private Cookie teacher;

    @BeforeEach
    void setUp() throws Exception {
        store.clear();
        TestAccounts data = new TestAccounts(jdbc, passwords);
        long district = data.district();
        schoolA = data.school(district);
        schoolB = data.school(district);
        directorA = login(data, "SCHOOL_DIRECTOR", "SCHOOL", schoolA);
        directorB = login(data, "SCHOOL_DIRECTOR", "SCHOOL", schoolB);
        admin = login(data, "SUPER_ADMIN", "SYSTEM", null);
        teacher = login(data, "TEACHER", "SCHOOL", schoolA);
        editor = data.user(TestAccounts.unique("aud.editor"), false, null, null, null);
        recordId = System.nanoTime();
        Instant now = Instant.now();
        log(now.minusSeconds(60), schoolA, recordId,
                "{\"phone\":\"012345678\",\"email\":\"sok@example.org\",\"nameLatin\":\"Sok\",\"idPoor\":true,"
                        + "\"guardian\":{\"phone\":\"097111222\"},\"maskedPhone\":\"012 *** 678\"}");
        log(now.minusSeconds(30), schoolB, recordId, "{\"nameLatin\":\"Dara\"}");
        log(now.minusSeconds(10), null, recordId, "{\"note\":\"system\"}");
        // 40 days ago: outside a 31-day search that ends today
        log(now.minusSeconds(40L * 86_400), schoolA, recordId + 1, "{\"nameLatin\":\"Old\"}");
    }

    private Cookie login(TestAccounts data, String role, String scope, Long id) throws Exception {
        String n = TestAccounts.unique("aud." + role.toLowerCase());
        data.user(n, false, role, scope, id);
        return TestAccounts.cookies(mvc, n)[0];
    }

    private void log(Instant at, Long school, long record, String newData) {
        jdbc.sql("insert into audit_logs (created_at, user_id, school_id, action, table_name, record_id, new_data, "
                        + "hash) values (?, ?, ?, 'UPDATE', 'students', ?, ?, ?)")
                .params(Timestamp.from(at), editor, school, record, newData, "0".repeat(64)).update();
    }

    private ResultActions get(Cookie who, String query) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/audit-logs?" + query).cookie(who).header(HttpHeaders.ACCEPT_LANGUAGE, "en"));
    }

    @Test
    void aDirectorSeesOnlyTheirSchoolAndPersonalDataIsMasked() throws Exception {
        get(directorA, "tableName=students&recordId=" + recordId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].schoolId").value(String.valueOf(schoolA)))
                .andExpect(jsonPath("$.items[0].userId").value(String.valueOf(editor)))
                .andExpect(jsonPath("$.items[0].newData.phone").value("012 *** 678"))
                .andExpect(jsonPath("$.items[0].newData.email").value("s***@example.org"))
                .andExpect(jsonPath("$.items[0].newData.idPoor").value("[hidden]"))
                .andExpect(jsonPath("$.items[0].newData.guardian.phone").value("097 *** 222"))
                .andExpect(jsonPath("$.items[0].newData.maskedPhone").value("012 *** 678"))
                .andExpect(jsonPath("$.items[0].newData.nameLatin").value("Sok"));
        get(directorB, "tableName=students&recordId=" + recordId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].newData.nameLatin").value("Dara"));
        // nationwide: every school and the system's own records, newest first, one page at a time
        get(admin, "tableName=students&recordId=" + recordId + "&limit=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].schoolId").doesNotExist())
                .andExpect(jsonPath("$.page.hasMore").value(true));
        // without AUDIT_VIEW
        get(teacher, "tableName=students&recordId=" + recordId).andExpect(status().isForbidden());
    }

    @Test
    void theUserSearchCoversAtMost31Days() throws Exception {
        LocalDate today = LocalDate.now(SchoolTime.ZONE);
        get(directorA, "userId=" + editor + "&from=" + today.minusDays(30) + "&to=" + today)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].recordId").value(String.valueOf(recordId)));
        get(admin, "userId=" + editor + "&from=" + today.minusDays(30) + "&to=" + today)
                .andExpect(jsonPath("$.items", hasSize(3)));
        get(admin, "userId=" + editor + "&from=" + today.minusDays(45) + "&to=" + today.minusDays(15))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].recordId").value(String.valueOf(recordId + 1)));
        // 32 days
        get(directorA, "userId=" + editor + "&from=" + today.minusDays(31) + "&to=" + today)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("to"));
        get(directorA, "userId=" + editor + "&from=" + today + "&to=" + today.minusDays(1))
                .andExpect(jsonPath("$.code").value("INVALID_DATE_RANGE"));
        get(directorA, "userId=" + editor)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("from"));
        get(directorA, "tableName=students")
                .andExpect(jsonPath("$.errors[0].field").value("recordId"));
        get(directorA, "")
                .andExpect(jsonPath("$.errors[0].field").value("userId"));
    }

    @Test
    void maskingLeavesOtherValuesAlone() {
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) AuditViewService.mask(null, Map.of(
                "telegram_chat_id", 123456, "password_hash", "x", "phones", List.of("012345678"),
                "status", "ACTIVE", "secret", "[encrypted]"));
        assertThat(out).containsEntry("telegram_chat_id", "[hidden]").containsEntry("password_hash", "[hidden]")
                .containsEntry("phones", List.of("012 *** 678")).containsEntry("status", "ACTIVE")
                .containsEntry("secret", "[encrypted]");
        assertThat(AuditViewService.MAX_DAYS).isEqualTo(31);
    }
}
