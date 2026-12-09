package kh.sms.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import kh.sms.auth.security.SessionCookies;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 테스트 데이터: 사용자·역할·지역·학교 생성, API 로그인.
 * Test data helper: creates users with roles, districts and schools, and logs in through the API.
 */
// req: TEST-PLAN §1 (integration tests on H2)
public final class TestAccounts {

    /** Password used for all test users. */
    public static final String PASSWORD = "Correct-Horse-1";

    private final JdbcClient jdbc;
    private final PasswordEncoder passwords;

    /**
     * 생성자.
     * Creates the helper.
     *
     * @param jdbc      JDBC client
     * @param passwords password encoder
     */
    public TestAccounts(JdbcClient jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    /**
     * 고유한 이름.
     * A unique name with a prefix.
     *
     * @param prefix prefix
     * @return unique name
     */
    public static String unique(String prefix) {
        return prefix + "." + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * 프놈펜(12)에 군 생성.
     * Creates a district in Phnom Penh (province 12).
     *
     * @return district ID
     */
    public long district() {
        // 1000-7999: codes 8xxx and up are left to the gazetteer import tests (8801 collided once)
        String code = String.format("%04d", (int) (Math.random() * 7000) + 1000);
        while (jdbc.sql("select count(*) from districts where code = ?").param(code).query(Integer.class).single() > 0) {
            code = String.format("%04d", (int) (Math.random() * 7000) + 1000);
        }
        jdbc.sql("insert into districts (province_id, code, name_kh, name_en) values (12, ?, 'ខណ្ឌតេស្ត', 'Test district')")
                .param(code).update();
        return jdbc.sql("select id from districts where code = ?").param(code).query(Long.class).single();
    }

    /**
     * 학교 생성 (H2: RLS 없음).
     * Creates a school directly (H2 has no row-level security).
     *
     * @param districtId district
     * @return school ID
     */
    public long school(long districtId) {
        String name = unique("សាលា");
        jdbc.sql("insert into schools (name_kh, name_en, district_id) values (?, ?, ?)")
                .param(name).param(name).param(districtId).update();
        long id = jdbc.sql("select id from schools where name_kh = ?").param(name).query(Long.class).single();
        jdbc.sql("insert into school_levels (school_id, level_id) values (?, 2)").param(id).update();
        return id;
    }

    /**
     * 역할을 가진 사용자 생성.
     * Creates a user with one role.
     *
     * @param username   username
     * @param mustChange first-login flag
     * @param roleCode   role code, or {@code null} for no role
     * @param scopeType  scope type of the role
     * @param scopeId    school / district / province ID or {@code null}
     * @return user ID
     */
    public long user(String username, boolean mustChange, String roleCode, String scopeType, Long scopeId) {
        jdbc.sql("""
                        insert into users (username, password_hash, display_name, phone, must_change_password)
                        values (?, ?, ?, '012345678', ?)""")
                .param(username).param(passwords.encode(PASSWORD)).param("Test " + username).param(mustChange)
                .update();
        long id = jdbc.sql("select id from users where username = ?").param(username).query(Long.class).single();
        if (roleCode != null) {
            String column = switch (scopeType) {
                case "SCHOOL" -> "school_id";
                case "DISTRICT" -> "district_id";
                case "PROVINCE" -> "province_id";
                default -> null;
            };
            if (column == null) {
                jdbc.sql("insert into user_roles (user_id, role_id, scope_type) "
                        + "select ?, id, scope_type from roles where code = ?").param(id).param(roleCode).update();
            } else {
                jdbc.sql("insert into user_roles (user_id, role_id, scope_type, " + column + ") "
                        + "select ?, id, scope_type, ? from roles where code = ?")
                        .param(id).param(scopeId).param(roleCode).update();
            }
        }
        return id;
    }

    /**
     * API 로그인 결과.
     * Logs in through the API.
     *
     * @param mvc      MockMvc
     * @param username username
     * @param password password
     * @return the MVC result
     * @throws Exception on failure
     */
    public static MvcResult login(MockMvc mvc, String username, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
    }

    /**
     * 로그인하고 쿠키 두 개를 돌려준다.
     * Logs in and returns the access and refresh cookies.
     *
     * @param mvc      MockMvc
     * @param username username
     * @return access cookie, refresh cookie
     * @throws Exception on failure
     */
    public static Cookie[] cookies(MockMvc mvc, String username) throws Exception {
        MvcResult r = login(mvc, username, PASSWORD);
        if (r.getResponse().getStatus() != 200) {
            throw new IllegalStateException("login failed: " + r.getResponse().getContentAsString());
        }
        return new Cookie[] {r.getResponse().getCookie(SessionCookies.ACCESS),
            r.getResponse().getCookie(SessionCookies.REFRESH)};
    }
}
