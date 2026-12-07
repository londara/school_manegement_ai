package kh.sms.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * H2 스키마와 기초 데이터 테스트 (Flyway: db/h2 + db/seed).
 * Tests the H2 schema and seed data loaded by Flyway (db/h2 + db/seed).
 */
// req: S1-T05, S1-T06, FR-ADM-008, BR-050, CONST-TECH-04
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class H2SchemaAndSeedTest {

    @Autowired
    private JdbcTemplate jdbc;

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    @Test
    void referenceDataIsSeeded() {
        assertThat(count("select count(*) from education_levels")).isEqualTo(3);
        assertThat(count("select count(*) from grades")).isEqualTo(12);
        assertThat(count("select count(*) from tracks")).isEqualTo(2);
        assertThat(count("select count(*) from provinces")).isEqualTo(25);
        assertThat(jdbc.queryForObject("select name_en from provinces where code = '12'", String.class))
                .isEqualTo("Phnom Penh");
        assertThat(jdbc.queryForObject("select name_kh from grades where id = 12", String.class))
                .isEqualTo("ថ្នាក់ទី១២");
    }

    @Test
    void rolesAndPermissionsAreSeeded() {
        assertThat(count("select count(*) from roles")).isEqualTo(9);
        assertThat(count("select count(*) from permissions")).isEqualTo(22);
        assertThat(count("""
                select count(*) from role_permissions rp join roles r on r.id = rp.role_id
                where r.code = 'SUPER_ADMIN'""")).isEqualTo(22);
        assertThat(count("""
                select count(*) from role_permissions rp join roles r on r.id = rp.role_id
                where r.code = 'TEACHER'""")).isEqualTo(5);
        // Only the super admin may manage schools (AMB-010)
        assertThat(count("""
                select count(*) from role_permissions rp
                join permissions p on p.id = rp.permission_id
                where p.code = 'SCHOOL_MANAGE'""")).isEqualTo(1);
        // Parents and students have no permission codes
        assertThat(count("""
                select count(*) from role_permissions rp join roles r on r.id = rp.role_id
                where r.code in ('PARENT', 'STUDENT')""")).isZero();
    }

    @Test
    void teacherRoleWithoutSchoolIsRejected() {
        long userId = createUser("teacher.no.school");
        assertThatThrownBy(() -> jdbc.update(
                "insert into user_roles (user_id, role_id, scope_type) values (?, 7, 'SCHOOL')", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void roleScopeMustMatchTheRole() {
        long userId = createUser("wrong.scope");
        // TEACHER is a SCHOOL role: giving it with scope NATIONAL breaks the composite foreign key
        assertThatThrownBy(() -> jdbc.update(
                "insert into user_roles (user_id, role_id, scope_type) values (?, 7, 'NATIONAL')", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A district officer with a school instead of a district breaks the CHECK
        assertThatThrownBy(() -> jdbc.update(
                "insert into user_roles (user_id, role_id, scope_type, province_id) values (?, 4, 'DISTRICT', 12)",
                userId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void validScopedRolesAreAccepted() {
        long userId = createUser("province.officer");
        int rows = jdbc.update(
                "insert into user_roles (user_id, role_id, scope_type, province_id) values (?, 3, 'PROVINCE', 12)",
                userId);
        assertThat(rows).isEqualTo(1);
        rows = jdbc.update("insert into user_roles (user_id, role_id, scope_type) values (?, 8, 'SELF')", userId);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void languageMustBeKhmerOrEnglish() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into users (username, password_hash, display_name, preferred_language)
                values ('fr.user', 'x', 'X', 'fr')"""))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private long createUser(String username) {
        jdbc.update("insert into users (username, password_hash, display_name) values (?, 'argon2-hash', 'Test')",
                username);
        Long id = jdbc.queryForObject("select id from users where username = ?", Long.class, username);
        assertThat(id).isNotNull();
        return id;
    }
}
