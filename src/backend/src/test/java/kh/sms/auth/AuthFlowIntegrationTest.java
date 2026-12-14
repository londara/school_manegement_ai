package kh.sms.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import kh.sms.auth.security.SessionCookies;
import kh.sms.shared.redis.InMemoryFastStore;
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
import org.springframework.test.web.servlet.MvcResult;

/**
 * 로그인·세션 흐름 통합 테스트 (UC-001).
 * Login and session flow integration tests (UC-001, TC-001-01..07).
 */
// req: FR-AUTH-001..005, FR-AUTH-008/009, BR-054, BR-055, NFR-SEC-AUTH, NFR-SEC-RATE, ADR-006
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthFlowIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private InMemoryFastStore store;
    @Autowired
    private kh.sms.auth.infrastructure.AccountRepository accounts;

    private TestAccounts data;

    @BeforeEach
    void setUp() {
        store.clear();
        data = new TestAccounts(jdbc, passwords);
    }

    private long teacher(String username, boolean mustChange) {
        long school = data.school(data.district());
        return data.user(username, mustChange, "TEACHER", "SCHOOL", school);
    }

    @Test
    void loginSetsSecureCookiesAndReturnsProfile() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        MvcResult r = TestAccounts.login(mvc, u, TestAccounts.PASSWORD);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        String setCookie = String.join("\n", r.getResponse().getHeaders(HttpHeaders.SET_COOKIE));
        assertThat(setCookie).contains(SessionCookies.ACCESS + "=", "HttpOnly", "Secure", "SameSite=Lax")
                .contains(SessionCookies.REFRESH + "=", "Path=/api/v1/auth");
        Cookie access = r.getResponse().getCookie(SessionCookies.ACCESS);

        mvc.perform(get("/api/v1/me").cookie(access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(u))
                .andExpect(jsonPath("$.roles[0].code").value("TEACHER"))
                .andExpect(jsonPath("$.roles[0].scopeType").value("SCHOOL"))
                .andExpect(jsonPath("$.permissions", hasItem("ATTENDANCE_TAKE")))
                .andExpect(jsonPath("$.mustChangePassword").value(false));
    }

    @Test
    void wrongPasswordAndUnknownUserGiveTheSameAnswer() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        MvcResult wrong = TestAccounts.login(mvc, u, "not-the-password");
        MvcResult unknown = TestAccounts.login(mvc, TestAccounts.unique("ghost"), "whatever-password");
        assertThat(wrong.getResponse().getStatus()).isEqualTo(401).isEqualTo(unknown.getResponse().getStatus());
        assertThat(wrong.getResponse().getContentAsString()).contains("\"code\":\"INVALID_CREDENTIALS\"");
        assertThat(unknown.getResponse().getContentAsString()).contains("\"code\":\"INVALID_CREDENTIALS\"");
        assertThat(jdbc.sql("select count(*) from login_history where username_tried = ? and failure_reason = 'WRONG_PASSWORD'")
                .param(u).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void fiveWrongPasswordsLockTheAccount() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        for (int i = 0; i < 5; i++) {
            assertThat(TestAccounts.login(mvc, u, "wrong-" + i).getResponse().getContentAsString())
                    .contains("INVALID_CREDENTIALS");
            store.delete("rl:login:user:" + u.toLowerCase() + ":127.0.0.1");
        }
        MvcResult locked = TestAccounts.login(mvc, u, TestAccounts.PASSWORD);
        assertThat(locked.getResponse().getStatus()).isEqualTo(423);
        assertThat(locked.getResponse().getContentAsString()).contains("\"code\":\"ACCOUNT_LOCKED\"");
    }

    @Test
    void unknownUsernamesAreLockedTheSameWay() throws Exception {
        String ghost = TestAccounts.unique("ghost");
        for (int i = 0; i < 5; i++) {
            TestAccounts.login(mvc, ghost, "x-password-" + i);
            store.delete("rl:login:user:" + ghost.toLowerCase() + ":127.0.0.1");
        }
        assertThat(TestAccounts.login(mvc, ghost, "x").getResponse().getStatus()).isEqualTo(423);
    }

    @Test
    void disabledAccountIsReportedOnlyAfterCorrectPassword() throws Exception {
        String u = TestAccounts.unique("teacher");
        long id = teacher(u, false);
        jdbc.sql("update users set is_active = false where id = ?").param(id).update();
        assertThat(TestAccounts.login(mvc, u, "wrong-password").getResponse().getContentAsString())
                .contains("INVALID_CREDENTIALS");
        assertThat(TestAccounts.login(mvc, u, TestAccounts.PASSWORD).getResponse().getContentAsString())
                .contains("ACCOUNT_DISABLED");
    }

    // req: S7-T03 (RA-5-06) — an expired temporary password stops working, told only after the right password;
    // changing the password removes the limit
    @Test
    void anExpiredTemporaryPasswordIsRefusedAfterTheRightPasswordOnly() throws Exception {
        String u = TestAccounts.unique("teacher");
        long id = teacher(u, true);
        jdbc.sql("update users set temporary_password_expires_at = ? where id = ?")
                .params(java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)), id).update();
        assertThat(TestAccounts.login(mvc, u, "wrong-password").getResponse().getContentAsString())
                .contains("INVALID_CREDENTIALS");
        MvcResult expired = TestAccounts.login(mvc, u, TestAccounts.PASSWORD);
        assertThat(expired.getResponse().getStatus()).isEqualTo(401);
        assertThat(expired.getResponse().getContentAsString()).contains("TEMP_PASSWORD_EXPIRED");
        assertThat(expired.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).noneMatch(c -> c.contains("Max-Age=")
                && !c.contains("Max-Age=0"));
        assertThat(jdbc.sql("select count(*) from login_history where user_id = ? and failure_reason = "
                + "'TEMP_PASSWORD_EXPIRED'").param(id).query(Long.class).single()).isEqualTo(1);
        // still inside the time: works, and a changed password has no limit any more
        jdbc.sql("update users set temporary_password_expires_at = ? where id = ?")
                .params(java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600)), id).update();
        assertThat(TestAccounts.login(mvc, u, TestAccounts.PASSWORD).getResponse().getStatus()).isEqualTo(200);
        accounts.updatePassword(id, "x", false);
        assertThat(jdbc.sql("select count(*) from users where id = ? and temporary_password_expires_at is null")
                .param(id).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void firstLoginOnlyAllowsPasswordChange() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, true);
        Cookie[] c = TestAccounts.cookies(mvc, u);

        mvc.perform(get("/api/v1/grades").cookie(c[0]))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(get("/api/v1/me").cookie(c[0])).andExpect(status().isOk());

        mvc.perform(post("/api/v1/auth/change-password").with(csrf()).cookie(c[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong\",\"newPassword\":\"New-Password-9\"}"))
                .andExpect(jsonPath("$.code").value("WRONG_CURRENT_PASSWORD"));
        mvc.perform(post("/api/v1/auth/change-password").with(csrf()).cookie(c[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + TestAccounts.PASSWORD + "\",\"newPassword\":\"short\"}"))
                .andExpect(jsonPath("$.code").value("WEAK_PASSWORD"));
        mvc.perform(post("/api/v1/auth/change-password").with(csrf()).cookie(c[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + TestAccounts.PASSWORD + "\",\"newPassword\":\""
                                + TestAccounts.PASSWORD + "\"}"))
                .andExpect(jsonPath("$.code").value("PASSWORD_SAME_AS_OLD"));

        MvcResult changed = mvc.perform(post("/api/v1/auth/change-password").with(csrf()).cookie(c[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + TestAccounts.PASSWORD
                                + "\",\"newPassword\":\"New-Password-9\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(false))
                .andReturn();
        Cookie newAccess = changed.getResponse().getCookie(SessionCookies.ACCESS);
        mvc.perform(get("/api/v1/grades").cookie(newAccess)).andExpect(status().isOk());
        // the old access token was issued before the password change → rejected
        mvc.perform(get("/api/v1/grades").cookie(c[0]))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void refreshRotatesAndReuseRevokesTheSession() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        Cookie[] c = TestAccounts.cookies(mvc, u);

        MvcResult first = mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(c[1]))
                .andExpect(status().isOk()).andReturn();
        Cookie rotated = first.getResponse().getCookie(SessionCookies.REFRESH);
        assertThat(rotated.getValue()).isNotEqualTo(c[1].getValue());

        // the answer was lost on a weak network: the old token again, a moment later, still works (MJ-01) ...
        MvcResult retried = mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(c[1]))
                .andExpect(status().isOk()).andReturn();
        Cookie again = retried.getResponse().getCookie(SessionCookies.REFRESH);
        assertThat(again.getValue()).isNotEqualTo(rotated.getValue()).isNotEqualTo(c[1].getValue());

        // ... but long after it was replaced it counts as stolen: the whole device session is revoked
        long userId = jdbc.sql("select id from users where username = ?").param(u).query(Long.class).single();
        jdbc.sql("update user_sessions set revoked_at = ? where user_id = ? and revoke_reason = 'ROTATED'")
                .param(java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60))).param(userId).update();
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(c[1]))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(again))
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    // req: TM-002, release re-review N-01 (the 30 s grace must not revive a revoked device session)
    @Test
    void aJustRotatedTokenCannotReviveASessionAfterLogoutOrLogoutEverywhere() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);

        // logout of this device, then the token replaced a moment ago comes back
        Cookie[] c = TestAccounts.cookies(mvc, u);
        MvcResult first = mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(c[1]))
                .andExpect(status().isOk()).andReturn();
        mvc.perform(post("/api/v1/auth/logout").with(csrf())
                        .cookie(first.getResponse().getCookie(SessionCookies.ACCESS))
                        .cookie(first.getResponse().getCookie(SessionCookies.REFRESH)))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(c[1]))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_REVOKED"));

        // log out everywhere (also what a password reset or change does to the other devices)
        Cookie[] d = TestAccounts.cookies(mvc, u);
        MvcResult next = mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(d[1]))
                .andExpect(status().isOk()).andReturn();
        Cookie access = next.getResponse().getCookie(SessionCookies.ACCESS);
        mvc.perform(post("/api/v1/auth/logout-all").with(csrf()).cookie(access)).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(d[1]))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    void logoutEverywhereEndsSessionsAndOldAccessTokens() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        Cookie[] phone = TestAccounts.cookies(mvc, u);
        Cookie[] pc = TestAccounts.cookies(mvc, u);

        mvc.perform(get("/api/v1/me/sessions").cookie(pc[0]))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(post("/api/v1/auth/logout-all").with(csrf()).cookie(pc[0])).andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/me").cookie(phone[0]))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(phone[1]))
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
    }

    @Test
    void endOneDeviceAndLogout() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        Cookie[] a = TestAccounts.cookies(mvc, u);
        Cookie[] b = TestAccounts.cookies(mvc, u);
        String body = mvc.perform(get("/api/v1/me/sessions").cookie(a[0])).andReturn().getResponse().getContentAsString();
        String otherId = body.replaceAll("(?s).*\"id\":\"(\\d+)\",[^}]*\"current\":false.*", "$1");

        mvc.perform(delete("/api/v1/me/sessions/" + otherId).with(csrf()).cookie(a[0]))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(b[1]))
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        mvc.perform(delete("/api/v1/me/sessions/999999999").with(csrf()).cookie(a[0]))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/auth/logout").with(csrf()).cookie(a[0]).cookie(a[1]))
                .andExpect(status().isNoContent())
                .andExpect(header().stringValues(HttpHeaders.SET_COOKIE, hasItem(
                        org.hamcrest.Matchers.containsString(SessionCookies.ACCESS + "=;"))));
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(a[1]))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void profileCanBeUpdated() throws Exception {
        String u = TestAccounts.unique("teacher");
        teacher(u, false);
        Cookie[] c = TestAccounts.cookies(mvc, u);
        mvc.perform(patch("/api/v1/me").with(csrf()).cookie(c[0]).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferredLanguage\":\"en\",\"displayName\":\"Dara\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredLanguage").value("en"))
                .andExpect(jsonPath("$.displayName").value("Dara"));
        mvc.perform(patch("/api/v1/me").with(csrf()).cookie(c[0]).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"preferredLanguage\":\"fr\"}"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // req: ADR-006 #5 — regression (found in Sprint 2): a LOGGED-IN browser request without the CSRF token
    // must be refused too. Spring's resource-server support had skipped CSRF for cookie-authenticated calls.
    @Test
    void loggedInCookieRequestsWithoutCsrfTokenAreRejected() throws Exception {
        String username = TestAccounts.unique("csrf");
        data.user(username, false, "SCHOOL_ADMIN", "SCHOOL", data.school(data.district()));
        Cookie[] c = TestAccounts.cookies(mvc, username);
        mvc.perform(post("/api/v1/auth/logout-all").cookie(c[0]))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(patch("/api/v1/me").cookie(c[0]).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"x\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        // a wrong token is refused as well
        mvc.perform(post("/api/v1/auth/logout-all").cookie(c[0]).cookie(new Cookie("XSRF-TOKEN", "a"))
                        .header("X-XSRF-TOKEN", "b"))
                .andExpect(status().isForbidden());
        // with the token the same request works
        mvc.perform(post("/api/v1/auth/logout-all").with(csrf()).cookie(c[0]))
                .andExpect(status().isNoContent());
    }

    @Test
    void requestsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"a\",\"password\":\"b\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    @Test
    void csrfEndpointGivesAToken() throws Exception {
        mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                // MockMvc's security test support swaps in its own CSRF repository (header X-CSRF-TOKEN);
                // the running app uses CookieCsrfTokenRepository (header X-XSRF-TOKEN, cookie XSRF-TOKEN).
                .andExpect(jsonPath("$.headerName").isNotEmpty())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    // req: NFR-SEC-RATE, PM decision P-4 (10 a minute per username and address; another address is not blocked)
    @Test
    void loginIsRateLimitedPerUsernameAndAddress() throws Exception {
        String u = TestAccounts.unique("teacher");
        long id = teacher(u, false);
        for (int i = 0; i < 10; i++) {
            TestAccounts.login(mvc, u, "wrong");
            jdbc.sql("update users set failed_login_count = 0, locked_until = null where username = ?").param(u).update();
            store.delete(kh.sms.auth.infrastructure.AccountRepository.attemptsKey(id));
        }
        MvcResult limited = TestAccounts.login(mvc, u, TestAccounts.PASSWORD);
        assertThat(limited.getResponse().getStatus()).isEqualTo(429);
        assertThat(limited.getResponse().getHeader("Retry-After")).isNotBlank();
        // the same user from another address (another school, home) still gets in
        mvc.perform(post("/api/v1/auth/login").with(csrf()).with(r -> { r.setRemoteAddr("10.20.30.40"); return r; })
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + u + "\",\"password\":\"" + TestAccounts.PASSWORD + "\"}"))
                .andExpect(status().isOk());
    }

    // req: FR-AUTH-002, NFR-SEC-RATE, re-review N3-01 (parallel guesses from many addresses: at most 5 are checked)
    @Test
    void parallelGuessesFromManyAddressesAreCappedAtTheLockLimit() throws Exception {
        String u = TestAccounts.unique("teacher");
        long id = teacher(u, false);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(20);
        try {
            java.util.List<java.util.concurrent.Future<Integer>> answers = new java.util.ArrayList<>();
            for (int i = 0; i < 20; i++) {
                String address = "10.9.0." + (i + 1);
                answers.add(pool.submit(() -> mvc.perform(post("/api/v1/auth/login").with(csrf())
                                .with(r -> { r.setRemoteAddr(address); return r; })
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content("{\"username\":\"" + u + "\",\"password\":\"guess-" + address + "\"}"))
                        .andReturn().getResponse().getStatus()));
            }
            for (java.util.concurrent.Future<Integer> a : answers) {
                assertThat(a.get()).isIn(401, 423);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("select count(*) from login_history where user_id = ? and failure_reason = 'WRONG_PASSWORD'")
                .param(id).query(Integer.class).single()).isLessThanOrEqualTo(5);
        // and the right password is refused too until the lock period ends
        assertThat(TestAccounts.login(mvc, u, TestAccounts.PASSWORD).getResponse().getStatus()).isEqualTo(423);
    }

    // req: NFR-SEC-RATE, PM decision P-4 (one school behind one address: 25 different users all log in)
    @Test
    void aWholeSchoolBehindOneAddressCanLogIn() throws Exception {
        for (int i = 0; i < 25; i++) {
            String u = TestAccounts.unique("teacher");
            teacher(u, false);
            assertThat(TestAccounts.login(mvc, u, TestAccounts.PASSWORD).getResponse().getStatus()).isEqualTo(200);
        }
    }

    @Test
    void garbageTokenIsUnauthenticated() throws Exception {
        mvc.perform(get("/api/v1/me").cookie(new Cookie(SessionCookies.ACCESS, "not.a.jwt")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized());
    }
}
