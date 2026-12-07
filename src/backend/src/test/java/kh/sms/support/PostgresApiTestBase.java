package kh.sms.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * PostgreSQL API 테스트 기반: 실제 RLS 아래에서 앱 역할로 API 를 실행.
 * Base for API integration tests on real PostgreSQL (RA-2-01): the whole app runs against its own database
 * {@code sms_api_test}, migrated by the owner, and connects as a login role that is a member of {@code sms_app} —
 * so row-level security applies exactly as in production. H2 cannot show these problems (three Sprint 2 bugs).
 *
 * <p>Runs only when {@code SMS_TEST_PG_URL}, {@code SMS_TEST_PG_USER} (a superuser) and {@code SMS_TEST_PG_PASSWORD}
 * are set (CI always). Safety: the database name must end in {@code _test}; the base database is used only to
 * create {@code sms_api_test}; the existing {@code sms_app} role is never changed (created only when missing), the
 * test login role has its own name.
 *
 * <p>Test data is written through {@link #owner()} (the superuser, not subject to RLS); requests go through
 * MockMvc and run as the app role.
 */
// req: RA-2-01, S3-T02, NFR-SEC-ACCESS, TEST-PLAN §2
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "SMS_TEST_PG_URL", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class PostgresApiTestBase {

    static final String DATABASE = "sms_api_test";
    static final String APP_LOGIN = "sms_api_test_app";
    static final String APP_PASSWORD = "api-test-only";
    private static boolean prepared;

    static String baseUrl() {
        return System.getenv("SMS_TEST_PG_URL");
    }

    /**
     * 테스트 DB URL.
     * JDBC URL of the API test database (same server, database {@code sms_api_test}).
     *
     * @return the URL
     */
    protected static String apiUrl() {
        return baseUrl().replaceAll("/[^/?]+(\\?.*)?$", "/" + DATABASE + "$1");
    }

    private static Connection superuser(String url) throws SQLException {
        return DriverManager.getConnection(url, System.getenv("SMS_TEST_PG_USER"), System.getenv("SMS_TEST_PG_PASSWORD"));
    }

    /** Creates a fresh {@code sms_api_test} and the roles, once per test run. */
    static synchronized void prepare() {
        if (prepared) {
            return;
        }
        String base = baseUrl().replaceAll("^.*/([^/?]+).*$", "$1");
        if (!base.endsWith("_test")) {
            throw new IllegalStateException("Refusing to use '" + base + "': SMS_TEST_PG_URL must name a *_test database");
        }
        try (Connection c = superuser(baseUrl()); Statement s = c.createStatement()) {
            s.execute("drop database if exists " + DATABASE + " with (force)");
            s.execute("create database " + DATABASE + " encoding 'UTF8' template template0");
            s.execute("""
                    do $$ begin
                        if not exists (select 1 from pg_roles where rolname = 'sms_app') then
                            create role sms_app nologin;
                        end if;
                        if not exists (select 1 from pg_roles where rolname = '%s') then
                            create role %s login password '%s';
                        end if;
                    end $$""".formatted(APP_LOGIN, APP_LOGIN, APP_PASSWORD));
            s.execute("grant sms_app to " + APP_LOGIN);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot prepare " + DATABASE, e);
        }
        prepared = true;
    }

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        prepare();
        registry.add("spring.datasource.url", PostgresApiTestBase::apiUrl);
        registry.add("spring.datasource.username", () -> APP_LOGIN);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", PostgresApiTestBase::apiUrl);
        registry.add("spring.flyway.user", () -> System.getenv("SMS_TEST_PG_USER"));
        registry.add("spring.flyway.password", () -> System.getenv("SMS_TEST_PG_PASSWORD"));
        registry.add("spring.flyway.locations", () -> "classpath:db/migration,classpath:db/seed");
    }

    /**
     * 소유자(RLS 미적용) 연결 — 테스트 데이터 준비용.
     * A connection as the database owner (not subject to row-level security) for preparing test data.
     *
     * @return JDBC client
     */
    protected static JdbcClient owner() {
        DriverManagerDataSource ds = new DriverManagerDataSource(apiUrl(), System.getenv("SMS_TEST_PG_USER"),
                System.getenv("SMS_TEST_PG_PASSWORD"));
        return JdbcClient.create(ds);
    }
}
