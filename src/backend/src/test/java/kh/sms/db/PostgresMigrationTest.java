package kh.sms.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 로컬 PostgreSQL 테스트 DB에서 마이그레이션 검증 (Docker 불필요).
 * Checks the migrations on a local PostgreSQL test database — the features H2 cannot test
 * (TEST-PLAN §2): partitions, append-only grants, the role scope CHECK, expression indexes, pg_trgm.
 *
 * <p>No Docker (PM decision 2026-12-03). Runs only when these environment variables are set:
 * <ul>
 *   <li>{@code SMS_TEST_PG_URL} — e.g. {@code jdbc:postgresql://localhost:5432/sms_test}</li>
 *   <li>{@code SMS_TEST_PG_USER} / {@code SMS_TEST_PG_PASSWORD} — a superuser (it recreates the schema)</li>
 * </ul>
 * Safety: the test wipes the schema, so it refuses any database whose name does not end in {@code _test}.
 * The app role {@code sms_app} is created as NOLOGIN and used through {@code SET ROLE}; no password is created.
 */
// req: S1-T05, TEST-PLAN §2, ADR-003, ADR-005, BR-050, CONST-TECH-04
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "SMS_TEST_PG_URL", matches = ".+")
class PostgresMigrationTest {

    static final String APP_ROLE = "sms_app";

    static String url() {
        return System.getenv("SMS_TEST_PG_URL");
    }

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), System.getenv("SMS_TEST_PG_USER"),
                System.getenv("SMS_TEST_PG_PASSWORD"));
    }

    @BeforeAll
    static void recreateSchemaAndMigrate() throws SQLException {
        String database = url().replaceAll("^.*/([^/?]+).*$", "$1");
        if (!database.endsWith("_test")) {
            throw new IllegalStateException("Refusing to wipe database '" + database
                    + "': SMS_TEST_PG_URL must point to a database whose name ends with _test");
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("drop schema if exists public cascade");
            s.execute("create schema public");
            s.execute("""
                    do $$ begin
                        if not exists (select 1 from pg_roles where rolname = 'sms_app') then
                            create role sms_app nologin;
                        end if;
                    end $$""");
        }
        Flyway.configure()
                .dataSource(url(), System.getenv("SMS_TEST_PG_USER"), System.getenv("SMS_TEST_PG_PASSWORD"))
                .locations("classpath:db/migration", "classpath:db/seed")
                .load()
                .migrate();
    }

    static long scalar(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    static String text(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void seedDataIsLoaded() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            assertThat(scalar(s, "select count(*) from provinces")).isEqualTo(25);
            assertThat(scalar(s, "select count(*) from roles")).isEqualTo(9);
            assertThat(scalar(s, "select count(*) from role_permissions")).isPositive();
        }
    }

    @Test
    void monthlyPartitionsExistAheadAndHelperIsIdempotent() throws SQLException {
        String count = """
                select count(*) from pg_inherits i join pg_class p on p.oid = i.inhparent
                where p.relname = 'audit_logs'""";
        try (Connection c = connect(); Statement s = c.createStatement()) {
            long before = scalar(s, count);
            assertThat(before).as("default partition + current month + 12 ahead").isEqualTo(14);
            s.execute("select ensure_monthly_partitions('audit_logs', 12)");
            assertThat(scalar(s, count)).isEqualTo(before);
        }
    }

    @Test
    void appRoleCanInsertButNeverChangeAuditLogs() throws SQLException {
        String partition;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            try (ResultSet rs = s.executeQuery("""
                    select c.relname from pg_inherits i join pg_class c on c.oid = i.inhrelid
                    join pg_class p on p.oid = i.inhparent where p.relname = 'audit_logs' limit 1""")) {
                rs.next();
                partition = rs.getString(1);
            }
            s.execute("set role " + APP_ROLE);
            s.executeUpdate("""
                    insert into audit_logs (action, table_name, record_id, hash)
                    values ('UPDATE', 'scores', 1, repeat('a', 64))""");
            assertThat(scalar(s, "select count(*) from audit_logs")).isPositive();
            assertThatThrownBy(() -> s.executeUpdate("update audit_logs set reason = 'x'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> s.executeUpdate("delete from audit_logs"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> s.executeUpdate("delete from " + partition))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        }
    }

    @Test
    void appRoleCannotTouchFlywayHistoryOrCreateTables() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            assertThatThrownBy(() -> s.executeQuery("select * from flyway_schema_history"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> s.execute("create table hack (id int)"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    void roleScopeRulesAreEnforced() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("""
                    insert into users (username, password_hash, display_name)
                    values ('pg.teacher', 'argon2-hash', 'Teacher')""");
            long userId = scalar(s, "select id from users where username = 'pg.teacher'");
            assertThatThrownBy(() -> s.executeUpdate(
                    "insert into user_roles (user_id, role_id, scope_type) values (" + userId + ", 7, 'SCHOOL')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_user_roles_scope");
            assertThatThrownBy(() -> s.executeUpdate(
                    "insert into user_roles (user_id, role_id, scope_type) values (" + userId + ", 7, 'NATIONAL')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_user_roles_role_scope");

            s.executeUpdate("insert into user_roles (user_id, role_id, scope_type) values (" + userId + ", 8, 'SELF')");
            assertThatThrownBy(() -> s.executeUpdate(
                    "insert into user_roles (user_id, role_id, scope_type) values (" + userId + ", 8, 'SELF')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("uq_user_roles_assignment");
        }
    }

    @Test
    void rowLevelSecurityLimitsSchoolsToTheUsersScope() throws SQLException {
        long schoolA;
        long schoolB;
        long districtA;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (12, '9901', 'A', 'A')");
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (2, '9902', 'B', 'B')");
            districtA = scalar(s, "select id from districts where code = '9901'");
            long districtB = scalar(s, "select id from districts where code = '9902'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('rls-a', " + districtA + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('rls-b', " + districtB + ")");
            schoolA = scalar(s, "select id from schools where name_kh = 'rls-a'");
            schoolB = scalar(s, "select id from schools where name_kh = 'rls-b'");
        }
        String count = "select count(*) from schools where name_kh like 'rls-%'";
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            // no scope set: nothing visible
            assertThat(scalar(s, count)).isZero();
            // one school
            s.execute("select set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, count)).isEqualTo(1);
            // a district
            s.execute("select set_config('app.school_ids', '', false), set_config('app.district_ids', '"
                    + districtA + "', false)");
            assertThat(scalar(s, "select id from schools where name_kh like 'rls-%'")).isEqualTo(schoolA);
            // a province (Battambang = 2)
            s.execute("select set_config('app.district_ids', '', false), set_config('app.province_ids', '2', false)");
            assertThat(scalar(s, "select id from schools where name_kh like 'rls-%'")).isEqualTo(schoolB);
            // without nationwide scope the app role cannot change schools
            assertThat(s.executeUpdate("update schools set name_en = 'x' where id = " + schoolB)).isZero();
            assertThatThrownBy(() -> s.executeUpdate(
                    "insert into schools (name_kh, district_id) values ('rls-c', " + districtA + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // nationwide scope sees and may change everything
            s.execute("select set_config('app.scope', 'ALL', false)");
            assertThat(scalar(s, count)).isEqualTo(2);
            assertThat(s.executeUpdate("update schools set name_en = 'ok' where id = " + schoolB)).isEqualTo(1);
        }
    }

    // req: S2-T01 — Sprint 2 tables: database rules that back up the services (BR-002/004/005/064, BR-030)
    @Test
    void sprint2ConstraintsGuardTheBusinessRules() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (12, '9911', 'C', 'C')");
            long district = scalar(s, "select id from districts where code = '9911'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('s2-a', " + district + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('s2-b', " + district + ")");
            long schoolA = scalar(s, "select id from schools where name_kh = 's2-a'");
            long schoolB = scalar(s, "select id from schools where name_kh = 's2-b'");

            // BR-064: one current academic year
            s.executeUpdate("insert into academic_years (name, start_date, end_date, is_current) "
                    + "values ('2090-2091', '2090-11-01', '2091-08-31', true)");
            assertThatThrownBy(() -> s.executeUpdate("insert into academic_years (name, start_date, end_date, is_current) "
                    + "values ('2091-2092', '2091-11-01', '2092-08-31', true)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ux_academic_years_current");
            long year = scalar(s, "select id from academic_years where name = '2090-2091'");

            // one semester exam per semester; monthly tests need a month
            s.executeUpdate("insert into semesters (academic_year_id, number, start_date, end_date) "
                    + "values (" + year + ", 1, '2090-11-01', '2091-03-31')");
            long semester = scalar(s, "select id from semesters where academic_year_id = " + year);
            String exam = "insert into assessment_periods (academic_year_id, semester_id, period_type, name_kh, name_en) "
                    + "values (" + year + ", " + semester + ", 'SEMESTER_EXAM', 'ប្រឡងឆមាស', 'Semester exam')";
            s.executeUpdate(exam);
            assertThatThrownBy(() -> s.executeUpdate(exam))
                    .isInstanceOf(SQLException.class).hasMessageContaining("uq_assessment_periods");
            assertThatThrownBy(() -> s.executeUpdate("insert into assessment_periods "
                    + "(academic_year_id, semester_id, period_type, name_kh, name_en) values ("
                    + year + ", " + semester + ", 'MONTHLY_TEST', 'x', 'x')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_assessment_periods_month");

            // BR-030: no duplicate curriculum rule, also when the track is empty
            s.executeUpdate("insert into subjects (code, name_kh, name_en) values ('S2MATH', 'គណិត', 'Math')");
            long subject = scalar(s, "select id from subjects where code = 'S2MATH'");
            String rule = "insert into curriculum_subjects (academic_year_id, grade_id, subject_id, max_score) values ("
                    + year + ", 7, " + subject + ", 50)";
            s.executeUpdate(rule);
            assertThatThrownBy(() -> s.executeUpdate(rule))
                    .isInstanceOf(SQLException.class).hasMessageContaining("uq_curriculum_subjects");
            assertThat(scalar(s, "select count(*) from grades where has_tracks")).isEqualTo(3);   // EXT-003

            s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values ("
                    + schoolA + ", " + year + ", 7, '7A')");
            s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values ("
                    + schoolA + ", " + year + ", 7, '7B')");
            long classA = scalar(s, "select id from classes where name = '7A' and school_id = " + schoolA);
            long classB = scalar(s, "select id from classes where name = '7B' and school_id = " + schoolA);
            s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values "
                    + "('S2-0001', " + schoolA + ", 'សុខ ដារា', 'M', '2078-01-02')");
            long student = scalar(s, "select id from students where student_code = 'S2-0001'");

            // BR-002: active in one class only
            s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) values ("
                    + student + ", " + classA + ", " + schoolA + ", '2090-11-01')");
            assertThatThrownBy(() -> s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) "
                    + "values (" + student + ", " + classB + ", " + schoolA + ", '2090-11-01')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ux_enrollments_active_student");
            // the copied school_id must be the class's school
            assertThatThrownBy(() -> s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on, status, left_on) "
                    + "values (" + student + ", " + classB + ", " + schoolB + ", '2090-11-01', 'COMPLETED', null)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_enrollments_class");
            // BR-004: dropping out needs a date and a reason
            assertThatThrownBy(() -> s.executeUpdate("update enrollments set status = 'DROPPED_OUT', left_on = '2091-01-10' "
                    + "where student_id = " + student))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_enrollments_reason");

            // BR-005: one main contact per student
            for (String name : new String[] {"g1", "g2"}) {
                s.executeUpdate("insert into guardians (name_kh, registered_school_id) values ('" + name + "', " + schoolA + ")");
            }
            long g1 = scalar(s, "select id from guardians where name_kh = 'g1'");
            long g2 = scalar(s, "select id from guardians where name_kh = 'g2'");
            s.executeUpdate("insert into student_guardians (student_id, guardian_id, relationship, is_primary) values ("
                    + student + ", " + g1 + ", 'MOTHER', true)");
            assertThatThrownBy(() -> s.executeUpdate("insert into student_guardians (student_id, guardian_id, relationship, is_primary) "
                    + "values (" + student + ", " + g2 + ", 'FATHER', true)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ux_student_guardians_primary");
        }
    }

    // req: S2-T01, NFR-SEC-ACCESS — RLS on the Sprint 2 tables for a school-scoped user
    @Test
    void rowLevelSecurityLimitsPeopleAndClassesToTheSchool() throws SQLException {
        long schoolA;
        long schoolB;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (3, '9921', 'D', 'D')");
            long district = scalar(s, "select id from districts where code = '9921'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('rls2-a', " + district + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('rls2-b', " + district + ")");
            schoolA = scalar(s, "select id from schools where name_kh = 'rls2-a'");
            schoolB = scalar(s, "select id from schools where name_kh = 'rls2-b'");
            s.executeUpdate("insert into academic_years (name, start_date, end_date) values ('2080-2081', '2080-11-01', '2081-08-31')");
            long year = scalar(s, "select id from academic_years where name = '2080-2081'");
            for (long school : new long[] {schoolA, schoolB}) {
                String tag = school == schoolA ? "a" : "b";
                s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values ("
                        + school + ", " + year + ", 8, 'rls2-" + tag + "')");
                s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values ('RLS2-"
                        + tag + "', " + school + ", 'n', 'F', '2068-05-05')");
                s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) select st.id, cl.id, "
                        + school + ", '2080-11-01' from students st, classes cl where st.student_code = 'RLS2-" + tag
                        + "' and cl.name = 'rls2-" + tag + "'");
                s.executeUpdate("insert into staff (name_kh, registered_school_id) values ('rls2-staff-" + tag + "', " + school + ")");
                s.executeUpdate("insert into school_staff (school_id, staff_id, position, start_date) select " + school
                        + ", id, 'TEACHER', '2080-11-01' from staff where name_kh = 'rls2-staff-" + tag + "'");
                s.executeUpdate("insert into guardians (name_kh, registered_school_id) values ('rls2-g-" + tag + "', " + school + ")");
                s.executeUpdate("insert into student_guardians (student_id, guardian_id, relationship) select st.id, g.id, 'MOTHER' "
                        + "from students st, guardians g where st.student_code = 'RLS2-" + tag + "' and g.name_kh = 'rls2-g-" + tag + "'");
            }
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            s.execute("select set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, "select count(*) from students where student_code like 'RLS2-%'")).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from classes where name like 'rls2-%'")).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from enrollments e join classes cl on cl.id = e.class_id "
                    + "where cl.name like 'rls2-%'")).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from staff where name_kh like 'rls2-staff-%'")).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from guardians where name_kh like 'rls2-g-%'")).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from student_guardians sg join guardians g on g.id = sg.guardian_id "
                    + "where g.name_kh like 'rls2-g-%'")).isEqualTo(1);
            // writing into another school is refused
            assertThatThrownBy(() -> s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) "
                    + "values ('RLS2-x', " + schoolB + ", 'n', 'M', '2068-01-01')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            assertThatThrownBy(() -> s.executeUpdate("insert into staff (name_kh, registered_school_id) values ('x', " + schoolB + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // own school: INSERT ... RETURNING works before the first assignment exists
            try (ResultSet rs = s.executeQuery("insert into staff (name_kh, registered_school_id) values ('rls2-new', "
                    + schoolA + ") returning id")) {
                assertThat(rs.next()).isTrue();
            }
            // nationwide scope sees both schools
            s.execute("select set_config('app.scope', 'ALL', false)");
            assertThat(scalar(s, "select count(*) from students where student_code like 'RLS2-%'")).isEqualTo(2);
        }
    }

    // req: S3-T04, BR-020/021, NFR-SCALE-04 — attendance partitions per year, one session per class and day, RLS
    @Test
    void attendanceIsPartitionedByYearAndLimitedToTheSchool() throws SQLException {
        long schoolA;
        long schoolB;
        long year;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (4, '9931', 'D', 'D')");
            long district = scalar(s, "select id from districts where code = '9931'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('att-a', " + district + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('att-b', " + district + ")");
            schoolA = scalar(s, "select id from schools where name_kh = 'att-a'");
            schoolB = scalar(s, "select id from schools where name_kh = 'att-b'");
            s.executeUpdate("insert into academic_years (name, start_date, end_date) values ('2095-2096', '2095-11-01', '2096-08-31')");
            year = scalar(s, "select id from academic_years where name = '2095-2096'");
            // the app creates a year's partitions through the owner-rights function; running it twice is harmless
            s.execute("select ensure_attendance_partitions(" + year + ")");
            s.execute("select ensure_attendance_partitions(" + year + ")");
            assertThat(scalar(s, "select count(*) from pg_class where relname in ('attendance_sessions_y" + year
                    + "', 'attendance_records_y" + year + "')")).isEqualTo(2);
            s.executeUpdate("insert into users (username, password_hash, display_name) values ('att.teacher', 'x', 'T')");
            long user = scalar(s, "select id from users where username = 'att.teacher'");
            for (long school : new long[] {schoolA, schoolB}) {
                String tag = school == schoolA ? "a" : "b";
                s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values (" + school + ", "
                        + year + ", 7, 'att-" + tag + "')");
                s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values ('ATT-"
                        + tag + "', " + school + ", 'n', 'M', '2083-01-01')");
                s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) select st.id, cl.id, "
                        + school + ", '2095-11-01' from students st, classes cl where st.student_code = 'ATT-" + tag
                        + "' and cl.name = 'att-" + tag + "'");
                s.executeUpdate("insert into attendance_sessions (academic_year_id, class_id, school_id, attendance_date, taken_by) "
                        + "select " + year + ", id, " + school + ", '2095-11-05', " + user + " from classes where name = 'att-" + tag + "'");
                s.executeUpdate("insert into attendance_records (academic_year_id, attendance_session_id, enrollment_id, school_id, "
                        + "attendance_date, status) select " + year + ", se.id, e.id, " + school + ", '2095-11-05', 'LATE' "
                        + "from attendance_sessions se join enrollments e on e.class_id = se.class_id "
                        + "join classes cl on cl.id = se.class_id where cl.name = 'att-" + tag + "'");
            }
            // rows went into the year's own partition, not the default one
            assertThat(scalar(s, "select count(*) from attendance_sessions_y" + year)).isEqualTo(2);
            assertThat(scalar(s, "select count(*) from attendance_sessions_default")).isZero();
            // BR-020: one attendance per class per day
            assertThatThrownBy(() -> s.executeUpdate("insert into attendance_sessions (academic_year_id, class_id, school_id, "
                    + "attendance_date, taken_by) select " + year + ", id, school_id, '2095-11-05', " + user
                    + " from classes where name = 'att-a'"))
                    // on a partitioned table PostgreSQL names the partition's index, so check the error kind
                    .isInstanceOf(SQLException.class).hasMessageContaining("duplicate key");
            // BR-022: only late / absent statuses
            assertThatThrownBy(() -> s.executeUpdate("update attendance_records set status = 'PRESENT' where school_id = "
                    + schoolA)).isInstanceOf(SQLException.class).hasMessageContaining("ck_attendance_records_status");
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            s.execute("select set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, "select count(*) from attendance_sessions where academic_year_id = " + year)).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from attendance_records where academic_year_id = " + year)).isEqualTo(1);
            // the app role may create a year's partitions only through the function, never directly
            s.execute("select ensure_attendance_partitions(" + year + ")");
            assertThatThrownBy(() -> s.execute("create table attendance_x (id int)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        }
    }

    // req: S4-T01, BR-031..034, AMB-002, NFR-SCALE-04 — scores and results partitioned per year, a lock per school
    // refuses changes in the database too, RLS per school
    @Test
    void scoresArePartitionedLockedPerSchoolAndLimitedToTheSchool() throws SQLException {
        long schoolA;
        long schoolB;
        long year;
        long period;
        long user;
        long subject;
        long classB;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (4, '9932', 'D', 'D')");
            long district = scalar(s, "select id from districts where code = '9932'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('sco-a', " + district + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('sco-b', " + district + ")");
            schoolA = scalar(s, "select id from schools where name_kh = 'sco-a'");
            schoolB = scalar(s, "select id from schools where name_kh = 'sco-b'");
            long[] years = new long[2];
            long[] periods = new long[2];
            for (int i = 0; i < 2; i++) {
                int y = 2093 + i;
                s.executeUpdate("insert into academic_years (name, start_date, end_date) values ('" + y + "-" + (y + 1)
                        + "', '" + y + "-11-01', '" + (y + 1) + "-08-31')");
                years[i] = scalar(s, "select id from academic_years where name = '" + y + "-" + (y + 1) + "'");
                s.executeUpdate("insert into semesters (academic_year_id, number, start_date, end_date) values (" + years[i]
                        + ", 1, '" + y + "-11-01', '" + (y + 1) + "-03-31')");
                s.executeUpdate("insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, "
                        + "name_kh, name_en) select " + years[i] + ", id, 'MONTHLY_TEST', 12, 'ធ្នូ', 'December' "
                        + "from semesters where academic_year_id = " + years[i]);
                periods[i] = scalar(s, "select id from assessment_periods where academic_year_id = " + years[i]);
            }
            year = years[0];
            period = periods[0];
            // the owner-rights function creates every year-partitioned table's partition; running it twice is harmless,
            // and the V68 name still works
            s.execute("select ensure_year_partitions(" + year + ")");
            s.execute("select ensure_year_partitions(" + year + ")");
            s.execute("select ensure_attendance_partitions(" + year + ")");
            assertThat(scalar(s, "select count(*) from pg_class where relname in ('score_sheets_y" + year + "', 'scores_y"
                    + year + "', 'student_results_y" + year + "', 'attendance_sessions_y" + year
                    + "', 'attendance_records_y" + year + "')")).isEqualTo(5);
            s.executeUpdate("insert into subjects (code, name_kh, name_en) values ('SCO-TEST', 'គណិត', 'Maths')");
            subject = scalar(s, "select id from subjects where code = 'SCO-TEST'");
            s.executeUpdate("insert into users (username, password_hash, display_name) values ('sco.teacher', 'x', 'T')");
            user = scalar(s, "select id from users where username = 'sco.teacher'");
            for (long school : new long[] {schoolA, schoolB}) {
                String tag = school == schoolA ? "a" : "b";
                s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values (" + school + ", "
                        + year + ", 7, 'sco-" + tag + "')");
                s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values ('SCO-"
                        + tag + "', " + school + ", 'n', 'F', '2081-01-01')");
                s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) select st.id, cl.id, "
                        + school + ", '2093-11-01' from students st, classes cl where st.student_code = 'SCO-" + tag
                        + "' and cl.name = 'sco-" + tag + "'");
                s.executeUpdate("insert into score_sheets (academic_year_id, class_id, school_id, assessment_period_id, "
                        + "subject_id, entered_by) select " + year + ", id, school_id, " + period + ", " + subject + ", "
                        + user + " from classes where name = 'sco-" + tag + "'");
                s.executeUpdate("insert into scores (academic_year_id, score_sheet_id, school_id, class_id, enrollment_id, "
                        + "assessment_period_id, subject_id, score) select " + year + ", sh.id, sh.school_id, sh.class_id, "
                        + "e.id, sh.assessment_period_id, sh.subject_id, 47.25 from score_sheets sh "
                        + "join enrollments e on e.class_id = sh.class_id where sh.school_id = " + school);
                s.executeUpdate("insert into student_results (academic_year_id, school_id, class_id, enrollment_id, "
                        + "result_type, assessment_period_id, total_score, average, average_percent, class_rank, class_size) "
                        + "select " + year + ", school_id, class_id, id, 'PERIOD', " + period + ", 47.25, 47.25, 94.50, 1, 1 "
                        + "from enrollments where school_id = " + school);
            }
            classB = scalar(s, "select id from classes where name = 'sco-b'");
            // rows went into the year's own partitions, not the default ones
            assertThat(scalar(s, "select count(*) from scores_y" + year)).isEqualTo(2);
            assertThat(scalar(s, "select count(*) from scores_default")).isZero();
            assertThat(scalar(s, "select count(*) from student_results_y" + year)).isEqualTo(2);
            // BR-033: a score or absent, never both, and never negative
            assertThatThrownBy(() -> s.executeUpdate("update scores set is_absent = true where school_id = " + schoolA))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_scores_value");
            assertThatThrownBy(() -> s.executeUpdate("update scores set score = -1 where school_id = " + schoolA))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_scores_value");
            s.executeUpdate("update scores set score = null, is_absent = true where school_id = " + schoolB);
            // one score per student, subject and period
            assertThatThrownBy(() -> s.executeUpdate("insert into scores (academic_year_id, score_sheet_id, school_id, "
                    + "class_id, enrollment_id, assessment_period_id, subject_id, score) select academic_year_id, "
                    + "score_sheet_id, school_id, class_id, enrollment_id, assessment_period_id, subject_id, 1 from scores "
                    + "where school_id = " + schoolA)).isInstanceOf(SQLException.class).hasMessageContaining("duplicate key");
            // a period of another year is refused (PERIOD_WRONG_YEAR)
            long otherYearPeriod = periods[1];
            assertThatThrownBy(() -> s.executeUpdate("insert into score_sheets (academic_year_id, class_id, school_id, "
                    + "assessment_period_id, subject_id, entered_by) select " + year + ", id, school_id, " + otherYearPeriod
                    + ", " + subject + ", " + user + " from classes where name = 'sco-a'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_score_sheets_period");
            // a PERIOD result names its period and no semester; rank within the class size
            assertThatThrownBy(() -> s.executeUpdate("update student_results set semester_id = (select id from semesters "
                    + "where academic_year_id = " + year + ") where school_id = " + schoolA))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_student_results_type");
            assertThatThrownBy(() -> s.executeUpdate("update student_results set class_rank = 2 where school_id = " + schoolA))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_student_results_rank");
            // AMB-002 / BR-034: locked for school A only — A's scores cannot change, B's still can
            s.executeUpdate("insert into assessment_period_locks (assessment_period_id, school_id, locked_by) values ("
                    + period + ", " + schoolA + ", " + user + ")");
            assertThatThrownBy(() -> s.executeUpdate("update scores set score = 50 where school_id = " + schoolA))
                    .isInstanceOf(SQLException.class).hasMessageContaining("PERIOD_LOCKED");
            assertThatThrownBy(() -> s.executeUpdate("delete from scores where school_id = " + schoolA))
                    .isInstanceOf(SQLException.class).hasMessageContaining("PERIOD_LOCKED");
            assertThatThrownBy(() -> s.executeUpdate("update score_sheets set version = version + 1 where school_id = "
                    + schoolA)).isInstanceOf(SQLException.class).hasMessageContaining("PERIOD_LOCKED");
            // S4-T09: the service writes a sheet's rows as a JDBC batch; the trigger's refusal inside a real batch
            // is still recognised (the driver puts the server's message on the next exception)
            try (var batch = s.getConnection().prepareStatement("update scores set score = ? where school_id = ?")) {
                for (double v : new double[] {40, 41}) {
                    batch.setDouble(1, v);
                    batch.setLong(2, schoolA);
                    batch.addBatch();
                }
                Throwable refused = org.assertj.core.api.Assertions.catchThrowable(batch::executeBatch);
                assertThat(refused).isInstanceOf(java.sql.BatchUpdateException.class);
                assertThat(kh.sms.scores.application.ScoreService.lockedByDatabase(
                        new org.springframework.dao.UncategorizedDataAccessException("batch", refused) { })).isTrue();
            }
            assertThat(s.executeUpdate("update scores set score = 12.5, is_absent = false where school_id = " + schoolB))
                    .isEqualTo(1);
            // unlocking deletes the row; then A can change again
            s.executeUpdate("delete from assessment_period_locks where school_id = " + schoolA);
            assertThat(s.executeUpdate("update scores set score = 48 where school_id = " + schoolA)).isEqualTo(1);
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            s.execute("select set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, "select count(*) from score_sheets where academic_year_id = " + year)).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from scores where academic_year_id = " + year)).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from student_results where academic_year_id = " + year)).isEqualTo(1);
            // the app role can lock its own school's period, never another school's
            s.executeUpdate("insert into assessment_period_locks (assessment_period_id, school_id, locked_by) values ("
                    + period + ", " + schoolA + ", " + user + ")");
            assertThat(scalar(s, "select count(*) from assessment_period_locks where assessment_period_id = " + period))
                    .isEqualTo(1);
            assertThatThrownBy(() -> s.executeUpdate("insert into assessment_period_locks (assessment_period_id, school_id, "
                    + "locked_by) values (" + period + ", " + schoolB + ", " + user + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // nor write scores for another school
            assertThatThrownBy(() -> s.executeUpdate("insert into score_sheets (academic_year_id, class_id, school_id, "
                    + "assessment_period_id, subject_id, entered_by) values (" + year + ", " + classB + ", " + schoolB
                    + ", " + period + ", " + subject + ", " + user + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            s.execute("select ensure_year_partitions(" + year + ")");
            assertThatThrownBy(() -> s.execute("create table scores_x (id int)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        }
    }

    // req: S5-T01, S5-T04, BR-039, BR-051, AMB-004 — a parent sees only their own children, results and scores only once
    // published; a student sees only themselves; staff sessions are not affected
    @Test
    void familiesSeeOnlyTheirOwnChildrenAndOnlyPublishedResults() throws SQLException {
        long school;
        long year;
        long december;
        long january;
        long classId;
        long child;
        long stranger;
        long parent;
        long studentUser;
        long staffUser;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (4, '9933', 'D', 'D')");
            long district = scalar(s, "select id from districts where code = '9933'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('fam-school', " + district + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('fam-other', " + district + ")");
            school = scalar(s, "select id from schools where name_kh = 'fam-school'");
            s.executeUpdate("insert into academic_years (name, start_date, end_date) values ('2097-2098', '2097-11-01', "
                    + "'2098-08-31')");
            year = scalar(s, "select id from academic_years where name = '2097-2098'");
            s.executeUpdate("insert into semesters (academic_year_id, number, start_date, end_date) values (" + year
                    + ", 1, '2097-11-01', '2098-03-31')");
            for (int month : new int[] {12, 1}) {
                s.executeUpdate("insert into assessment_periods (academic_year_id, semester_id, period_type, period_month, "
                        + "name_kh, name_en) select " + year + ", id, 'MONTHLY_TEST', " + month + ", 'm" + month + "', 'm"
                        + month + "' from semesters where academic_year_id = " + year);
            }
            december = scalar(s, "select id from assessment_periods where academic_year_id = " + year + " and period_month = 12");
            january = scalar(s, "select id from assessment_periods where academic_year_id = " + year + " and period_month = 1");
            s.execute("select ensure_year_partitions(" + year + ")");
            s.executeUpdate("insert into subjects (code, name_kh, name_en) values ('FAM-TEST', 'គណិត', 'Maths')");
            long subject = scalar(s, "select id from subjects where code = 'FAM-TEST'");
            for (String u : new String[] {"fam.parent", "fam.student", "fam.staff"}) {
                s.executeUpdate("insert into users (username, password_hash, display_name) values ('" + u + "', 'x', 'u')");
            }
            parent = scalar(s, "select id from users where username = 'fam.parent'");
            studentUser = scalar(s, "select id from users where username = 'fam.student'");
            staffUser = scalar(s, "select id from users where username = 'fam.staff'");
            s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values (" + school + ", "
                    + year + ", 10, 'fam-10A')");
            classId = scalar(s, "select id from classes where name = 'fam-10A'");
            for (String code : new String[] {"FAM-CHILD", "FAM-STRANGER"}) {
                s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values ('"
                        + code + "', " + school + ", 'n', 'F', '2082-01-01')");
                s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) select id, " + classId
                        + ", " + school + ", '2097-11-01' from students where student_code = '" + code + "'");
            }
            child = scalar(s, "select id from students where student_code = 'FAM-CHILD'");
            stranger = scalar(s, "select id from students where student_code = 'FAM-STRANGER'");
            // the parent is the child's guardian; the stranger (grade 10) has their own student login
            s.executeUpdate("insert into guardians (name_kh, registered_school_id, user_id) values ('fam-g', " + school
                    + ", " + parent + ")");
            s.executeUpdate("insert into student_guardians (student_id, guardian_id, relationship, is_primary) select "
                    + child + ", id, 'MOTHER', true from guardians where name_kh = 'fam-g'");
            s.executeUpdate("update students set user_id = " + studentUser + " where id = " + stranger);
            // both students: scores in December and January, a December result, one absence
            for (long period : new long[] {december, january}) {
                s.executeUpdate("insert into score_sheets (academic_year_id, class_id, school_id, assessment_period_id, "
                        + "subject_id, entered_by) values (" + year + ", " + classId + ", " + school + ", " + period + ", "
                        + subject + ", " + staffUser + ")");
                s.executeUpdate("insert into scores (academic_year_id, score_sheet_id, school_id, class_id, enrollment_id, "
                        + "assessment_period_id, subject_id, score) select " + year + ", sh.id, sh.school_id, sh.class_id, "
                        + "e.id, sh.assessment_period_id, sh.subject_id, 40 from score_sheets sh join enrollments e on "
                        + "e.class_id = sh.class_id where sh.class_id = " + classId + " and sh.assessment_period_id = " + period);
            }
            s.executeUpdate("insert into student_results (academic_year_id, school_id, class_id, enrollment_id, result_type, "
                    + "assessment_period_id, total_score, average, average_percent, class_rank, class_size) select " + year
                    + ", school_id, class_id, id, 'PERIOD', " + december + ", 40, 40, 80, 1, 2 from enrollments where "
                    + "class_id = " + classId);
            s.executeUpdate("insert into attendance_sessions (academic_year_id, class_id, school_id, attendance_date, "
                    + "taken_by) values (" + year + ", " + classId + ", " + school + ", '2097-11-05', " + staffUser + ")");
            s.executeUpdate("insert into attendance_records (academic_year_id, attendance_session_id, enrollment_id, "
                    + "school_id, attendance_date, status) select " + year + ", a.id, e.id, " + school + ", '2097-11-05', "
                    + "'ABSENT_PERMISSION' from attendance_sessions a, enrollments e where a.class_id = " + classId
                    + " and e.class_id = " + classId);
        }
        String familyCounts = "select (select count(*) from students where id in (" + child + ", " + stranger + ")) || ',' || "
                + "(select count(*) from enrollments where class_id = " + classId + ") || ',' || "
                + "(select count(*) from classes where id = " + classId + ") || ',' || "
                + "(select count(*) from schools where name_kh like 'fam-%') || ',' || "
                + "(select count(*) from attendance_records where academic_year_id = " + year + ") || ',' || "
                + "(select count(*) from student_results where academic_year_id = " + year + ") || ',' || "
                + "(select count(*) from scores where academic_year_id = " + year + ") || ',' || "
                + "(select count(*) from result_publications where class_id = " + classId + ")";
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            // a parent: the child, its enrollment, class, school and absence; no result or score before publishing
            s.execute("select set_config('app.user_id', '" + parent + "', false), set_config('app.family', '1', false)");
            assertThat(text(s, familyCounts)).isEqualTo("1,1,1,1,1,0,0,0");
            // without the family flag (e.g. a staff session of the same user) the family rules give nothing
            s.execute("select set_config('app.family', '', false)");
            assertThat(text(s, familyCounts)).isEqualTo("0,0,0,0,0,0,0,0");
            // a student login sees only themselves
            s.execute("select set_config('app.user_id', '" + studentUser + "', false), set_config('app.family', '1', false)");
            assertThat(scalar(s, "select count(*) from students where id = " + child)).isZero();
            assertThat(scalar(s, "select count(*) from students where id = " + stranger)).isEqualTo(1);
        }
        // the director publishes December for the class
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into result_publications (academic_year_id, school_id, class_id, result_type, "
                    + "assessment_period_id, published_by) values (" + year + ", " + school + ", " + classId + ", 'PERIOD', "
                    + december + ", " + staffUser + ")");
            s.executeUpdate("update student_results set published_at = now() where class_id = " + classId);
            // one publication per class and result
            assertThatThrownBy(() -> s.executeUpdate("insert into result_publications (academic_year_id, school_id, "
                    + "class_id, result_type, assessment_period_id, published_by) values (" + year + ", " + school + ", "
                    + classId + ", 'PERIOD', " + december + ", " + staffUser + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("uq_result_publications");
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            s.execute("select set_config('app.user_id', '" + parent + "', false), set_config('app.family', '1', false)");
            // now the child's December result and December score, never January's score, never the stranger's rows
            assertThat(text(s, familyCounts)).isEqualTo("1,1,1,1,1,1,1,1");
            assertThat(scalar(s, "select count(*) from scores where assessment_period_id = " + january)).isZero();
            // a family reads, never writes
            assertThat(s.executeUpdate("update students set name_kh = 'x' where id = " + child)).isZero();
            assertThat(s.executeUpdate("update student_results set teacher_comment = 'x' where class_id = " + classId))
                    .isZero();
            assertThatThrownBy(() -> s.executeUpdate("insert into result_publications (academic_year_id, school_id, class_id, "
                    + "result_type, assessment_period_id, published_by) values (" + year + ", " + school + ", " + classId
                    + ", 'PERIOD', " + january + ", " + parent + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // staff of the school still see the whole class (the family rules add nothing for them)
            s.execute("select set_config('app.user_id', '" + staffUser + "', false), set_config('app.family', '', false), "
                    + "set_config('app.school_ids', '" + school + "', false)");
            assertThat(text(s, familyCounts)).isEqualTo("2,2,1,1,2,2,4,1");
        }
        // S5-T04 (V74): a confirmed recalculation withdraws the publication. The rules alone already hide the
        // publication and the scores (the result row itself is hidden when the calculation clears published_at).
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("update result_publications set withdrawn_at = now() where class_id = " + classId);
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            s.execute("select set_config('app.user_id', '" + parent + "', false), set_config('app.family', '1', false)");
            assertThat(text(s, familyCounts)).isEqualTo("1,1,1,1,1,1,0,0");
            s.execute("select set_config('app.user_id', '" + staffUser + "', false), set_config('app.family', '', false), "
                    + "set_config('app.school_ids', '" + school + "', false)");
            assertThat(text(s, familyCounts)).isEqualTo("2,2,1,1,2,2,4,1");
        }
    }

    // req: S6-T01, FR-COM-001/002, BR-063, ADR-010 — messages: own rows only, written by system sessions only;
    // announcements: written inside the target's scope, read by the school's families and by anyone for areas
    @Test
    void notificationsAndAnnouncementsFollowTheirRules() throws SQLException {
        long districtA;
        long districtB;
        long schoolA;
        long schoolB;
        long parent;
        long other;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (6, '9961', 'D', 'D')");
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (7, '9962', 'D', 'D')");
            districtA = scalar(s, "select id from districts where code = '9961'");
            districtB = scalar(s, "select id from districts where code = '9962'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('com-a', " + districtA + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('com-b', " + districtA + ")");
            schoolA = scalar(s, "select id from schools where name_kh = 'com-a'");
            schoolB = scalar(s, "select id from schools where name_kh = 'com-b'");
            for (String u : new String[] {"com.parent", "com.other"}) {
                s.executeUpdate("insert into users (username, password_hash, display_name) values ('" + u + "', 'x', 'u')");
            }
            parent = scalar(s, "select id from users where username = 'com.parent'");
            other = scalar(s, "select id from users where username = 'com.other'");
            s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values "
                    + "('COM-CHILD', " + schoolA + ", 'n', 'F', '2015-01-01')");
            s.executeUpdate("insert into guardians (name_kh, registered_school_id, user_id) values ('com-g', " + schoolA
                    + ", " + parent + ")");
            s.executeUpdate("insert into student_guardians (student_id, guardian_id, relationship, is_primary) select "
                    + "st.id, g.id, 'FATHER', true from students st, guardians g where st.student_code = 'COM-CHILD' "
                    + "and g.name_kh = 'com-g'");
            for (long u : new long[] {parent, other}) {
                s.executeUpdate("insert into notifications (user_id, channel, priority, kind, message, status) values ("
                        + u + ", 'IN_APP', 2, 'RESULTS_READY', 'm', 'SENT')");
            }
            s.executeUpdate("insert into notifications (user_id, channel, priority, kind, message, dedupe_key) values ("
                    + parent + ", 'TELEGRAM', 1, 'ABSENCE_ALERT', 'm', 'ABS:com:1')");
            // one message per dedupe key (a job that runs twice)
            assertThatThrownBy(() -> s.executeUpdate("insert into notifications (user_id, channel, priority, kind, "
                    + "message, dedupe_key) values (" + parent + ", 'TELEGRAM', 1, 'ABSENCE_ALERT', 'm', 'ABS:com:1')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("uq_notifications_dedupe");
            // an in-app row is delivered when written; a row needs a recipient
            assertThatThrownBy(() -> s.executeUpdate("insert into notifications (user_id, channel, priority, kind) "
                    + "values (" + parent + ", 'IN_APP', 2, 'RESULTS_READY')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_notifications_in_app");
            assertThatThrownBy(() -> s.executeUpdate("insert into notifications (channel, priority, kind) "
                    + "values ('TELEGRAM', 0, 'BOT_REPLY')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_notifications_recipient");
            s.executeUpdate("insert into announcements (school_id, audience, title, body, created_by) values (" + schoolA
                    + ", 'PARENTS', 'com-a', 'b', " + other + ")");
            s.executeUpdate("insert into announcements (school_id, audience, title, body, created_by) values (" + schoolB
                    + ", 'ALL', 'com-b', 'b', " + other + ")");
            s.executeUpdate("insert into announcements (district_id, audience, title, body, created_by) values ("
                    + districtA + ", 'ALL', 'com-district', 'b', " + other + ")");
            s.executeUpdate("insert into announcements (audience, title, body, created_by) values ('ALL', 'com-country', "
                    + "'b', " + other + ")");
            // one target only
            assertThatThrownBy(() -> s.executeUpdate("insert into announcements (school_id, district_id, audience, title, "
                    + "body, created_by) values (" + schoolA + ", " + districtA + ", 'ALL', 't', 'b', " + other + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_announcements_target");
        }
        String seen = "select string_agg(title, ',' order by title) from announcements where title like 'com-%'";
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            // a parent: own messages only; may mark own in-app rows read, nothing else
            s.execute("select set_config('app.user_id', '" + parent + "', false), set_config('app.family', '1', false)");
            assertThat(scalar(s, "select count(*) from notifications where user_id in (" + parent + ", " + other + ")"))
                    .isEqualTo(2);
            assertThat(s.executeUpdate("update notifications set read_at = now() where channel = 'IN_APP'")).isEqualTo(1);
            assertThat(s.executeUpdate("update notifications set status = 'CANCELLED' where channel = 'TELEGRAM'"))
                    .isZero();
            assertThatThrownBy(() -> s.executeUpdate("insert into notifications (user_id, channel, priority, kind, "
                    + "message, status) values (" + other + ", 'IN_APP', 3, 'ANNOUNCEMENT', 'x', 'SENT')"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // the child's school, the district and the country; never another school; never writes
            assertThat(text(s, seen)).isEqualTo("com-a,com-country,com-district");
            assertThatThrownBy(() -> s.executeUpdate("insert into announcements (school_id, audience, title, body, "
                    + "created_by) values (" + schoolA + ", 'ALL', 'com-x', 'b', " + parent + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // school staff: own school only
            s.execute("select set_config('app.user_id', '" + other + "', false), set_config('app.family', '', false), "
                    + "set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, "select count(*) from notifications where user_id in (" + parent + ", " + other + ")"))
                    .isEqualTo(1);
            assertThat(text(s, seen)).isEqualTo("com-a,com-country,com-district");
            s.executeUpdate("insert into announcements (school_id, audience, title, body, created_by) values (" + schoolA
                    + ", 'STAFF', 'com-staff', 'b', " + other + ")");
            assertThatThrownBy(() -> s.executeUpdate("insert into announcements (school_id, audience, title, body, "
                    + "created_by) values (" + schoolB + ", 'ALL', 'com-x', 'b', " + other + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            assertThatThrownBy(() -> s.executeUpdate("insert into announcements (district_id, audience, title, body, "
                    + "created_by) values (" + districtA + ", 'ALL', 'com-x', 'b', " + other + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // a district officer: the district and its schools, never another district or the whole country
            s.execute("select set_config('app.school_ids', '', false), set_config('app.district_ids', '" + districtA
                    + "', false)");
            s.executeUpdate("insert into announcements (district_id, audience, title, body, created_by) values ("
                    + districtA + ", 'STAFF', 'com-officer', 'b', " + other + ")");
            s.executeUpdate("insert into announcements (school_id, audience, title, body, created_by) values (" + schoolB
                    + ", 'ALL', 'com-officer-b', 'b', " + other + ")");
            assertThatThrownBy(() -> s.executeUpdate("insert into announcements (district_id, audience, title, body, "
                    + "created_by) values (" + districtB + ", 'ALL', 'com-x', 'b', " + other + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            assertThatThrownBy(() -> s.executeUpdate("insert into announcements (audience, title, body, created_by) "
                    + "values ('ALL', 'com-x', 'b', " + other + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // a system session (job, sender) writes messages
            s.execute("select set_config('app.district_ids', '', false), set_config('app.scope', 'ALL', false)");
            s.executeUpdate("insert into notifications (user_id, channel, priority, kind, message) values (" + other
                    + ", 'TELEGRAM', 3, 'ANNOUNCEMENT', 'x')");
            assertThat(scalar(s, "select count(*) from notifications where user_id = " + other)).isEqualTo(2);
        }
    }

    // req: S7-T02, BR-010..014, BR-060/061, FR-RES-006 (PM 2026-12-10: summary only before accepting) — a transfer is
    // seen by both schools; the receiving school sees no student data until it accepts; student-owned history rows
    // follow the student; summaries are read inside the area and written only by system sessions
    @Test
    void transfersHistoryAndSummariesFollowTheirRules() throws SQLException {
        long districtA;
        long schoolA;
        long schoolB;
        long schoolC;
        long year;
        long student;
        long parent;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (8, '9971', 'D', 'D')");
            s.executeUpdate("insert into districts (province_id, code, name_kh, name_en) values (9, '9972', 'D', 'D')");
            districtA = scalar(s, "select id from districts where code = '9971'");
            long districtB = scalar(s, "select id from districts where code = '9972'");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('trf-a', " + districtA + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('trf-b', " + districtA + ")");
            s.executeUpdate("insert into schools (name_kh, district_id) values ('trf-c', " + districtB + ")");
            schoolA = scalar(s, "select id from schools where name_kh = 'trf-a'");
            schoolB = scalar(s, "select id from schools where name_kh = 'trf-b'");
            schoolC = scalar(s, "select id from schools where name_kh = 'trf-c'");
            s.executeUpdate("insert into academic_years (name, start_date, end_date) values ('2082-2083', '2082-11-01', '2083-08-31')");
            year = scalar(s, "select id from academic_years where name = '2082-2083'");
            s.executeUpdate("insert into users (username, password_hash, display_name) values ('trf.parent', 'x', 'u')");
            parent = scalar(s, "select id from users where username = 'trf.parent'");
            for (long school : new long[] {schoolA, schoolB}) {
                s.executeUpdate("insert into classes (school_id, academic_year_id, grade_id, name) values (" + school
                        + ", " + year + ", 9, 'trf-" + school + "')");
            }
            s.executeUpdate("insert into students (student_code, school_id, name_kh, gender, date_of_birth) values "
                    + "('TRF-1', " + schoolA + ", 'n', 'F', '2068-05-05')");
            student = scalar(s, "select id from students where student_code = 'TRF-1'");
            s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) select " + student
                    + ", id, " + schoolA + ", '2082-11-01' from classes where name = 'trf-" + schoolA + "'");
            long enrollmentA = scalar(s, "select id from enrollments where student_id = " + student);
            s.executeUpdate("insert into guardians (name_kh, registered_school_id, user_id) values ('trf-g', " + schoolA
                    + ", " + parent + ")");
            s.executeUpdate("insert into student_guardians (student_id, guardian_id, relationship, is_primary) select "
                    + student + ", id, 'MOTHER', true from guardians where name_kh = 'trf-g'");
            s.executeUpdate("insert into prior_education_records (student_id, academic_year_name, grade_id, "
                    + "school_name_text, result, entered_by) values (" + student + ", '2074-2075', 1, 'old', 'PROMOTED', "
                    + parent + ")");
            s.executeUpdate("insert into national_exam_results (student_id, academic_year_id, school_id, exam_type, "
                    + "overall_grade, passed, entered_by) values (" + student + ", " + year + ", " + schoolA
                    + ", 'GRADE_9', 'B', true, " + parent + ")");
            s.executeUpdate("insert into student_certificates (student_id, certificate_type, academic_year_id, school_id, "
                    + "entered_by) values (" + student + ", 'LOWER_SECONDARY_DIPLOMA', " + year + ", " + schoolA + ", "
                    + parent + ")");
            String request = "insert into student_transfers (student_id, from_school_id, to_school_id, from_enrollment_id, "
                    + "transfer_type, reason, requested_by) values (" + student + ", " + schoolA + ", " + schoolB + ", "
                    + enrollmentA + ", 'MID_YEAR', 'moved', " + parent + ")";
            s.executeUpdate(request);
            // BR-013: one waiting transfer per student
            assertThatThrownBy(() -> s.executeUpdate(request))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ux_student_transfers_waiting");
            assertThatThrownBy(() -> s.executeUpdate("insert into student_transfers (student_id, from_school_id, "
                    + "to_school_id, transfer_type, reason, requested_by) values (" + student + ", " + schoolA + ", "
                    + schoolB + ", 'FROM_OUTSIDE', 'r', " + parent + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_student_transfers_schools");
            assertThatThrownBy(() -> s.executeUpdate("insert into student_transfers (student_id, from_school_id, "
                    + "to_school_id, transfer_type, reason, status, decided_at, requested_by) values (" + student + ", "
                    + schoolA + ", " + schoolB + ", 'MID_YEAR', 'r', 'REJECTED', now(), " + parent + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_student_transfers_reject");
            assertThatThrownBy(() -> s.executeUpdate("insert into prior_education_records (student_id, academic_year_name, "
                    + "grade_id, school_name_text, result, entered_by) values (" + student + ", '2074-2076', 2, 'old', "
                    + "'PROMOTED', " + parent + ")"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("ck_prior_education_year");
            for (long school : new long[] {schoolA, schoolC}) {
                s.executeUpdate("insert into report_school_grade_summary (school_id, academic_year_id, grade_id, "
                        + "district_id, province_id, students_total, students_female) select id, " + year + ", 9, "
                        + "district_id, (select province_id from districts d where d.id = district_id), 1, 1 "
                        + "from schools where id = " + school);
            }
        }
        String transfers = "select count(*) from student_transfers where student_id = " + student;
        String students = "select count(*) from students where id = " + student;
        String prior = "select count(*) from prior_education_records where student_id = " + student;
        String exams = "select count(*) from national_exam_results where student_id = " + student;
        String certificates = "select count(*) from student_certificates where student_id = " + student;
        String history = "select count(*) from v_student_history where student_id = " + student;
        String summaries = "select string_agg(s.name_kh, ',' order by s.name_kh) from report_school_grade_summary r "
                + "join schools s on s.id = r.school_id where r.academic_year_id = " + year;
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            // school C (no transfer): nothing at all
            s.execute("select set_config('app.school_ids', '" + schoolC + "', false)");
            assertThat(scalar(s, transfers)).isZero();
            assertThat(scalar(s, students) + scalar(s, prior) + scalar(s, exams) + scalar(s, certificates)
                    + scalar(s, history)).isZero();
            // school B (receiving, not yet accepted): the transfer row only, never the student's data
            s.execute("select set_config('app.school_ids', '" + schoolB + "', false)");
            assertThat(scalar(s, transfers)).isEqualTo(1);
            assertThat(scalar(s, students) + scalar(s, prior) + scalar(s, exams) + scalar(s, certificates)
                    + scalar(s, history)).isZero();
            assertThat(s.executeUpdate("update student_transfers set version = version + 1 where student_id = " + student))
                    .isEqualTo(1);
            assertThat(text(s, summaries)).isNull();
            // school A (sending): everything, the history has the prior year and the enrollment
            s.execute("select set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, transfers) + scalar(s, students) + scalar(s, prior) + scalar(s, exams)
                    + scalar(s, certificates)).isEqualTo(5);
            assertThat(text(s, "select string_agg(source, ',' order by start_year) from v_student_history "
                    + "where student_id = " + student)).isEqualTo("PRIOR,ENROLLMENT");
            assertThat(text(s, summaries)).isEqualTo("trf-a");
            // only the refresh job (system scope) writes summaries
            assertThat(s.executeUpdate("update report_school_grade_summary set students_total = 9")).isZero();
            assertThatThrownBy(() -> s.executeUpdate("insert into report_school_grade_summary (school_id, "
                    + "academic_year_id, grade_id, district_id, province_id) values (" + schoolA + ", " + year
                    + ", 8, " + districtA + ", 8)"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("row-level security");
            // a district officer: summaries of the district's schools only
            s.execute("select set_config('app.school_ids', '', false), set_config('app.district_ids', '" + districtA
                    + "', false)");
            assertThat(text(s, summaries)).isEqualTo("trf-a");
            // the family: its child's prior years, exam and certificate, not the transfer
            s.execute("select set_config('app.district_ids', '', false), set_config('app.user_id', '" + parent
                    + "', false), set_config('app.family', '1', false)");
            assertThat(scalar(s, transfers)).isZero();
            assertThat(scalar(s, prior) + scalar(s, exams) + scalar(s, certificates)).isEqualTo(3);
            assertThat(text(s, summaries)).isNull();
        }
        // accepted: the student moves to school B (as the transfer service will do)
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("update enrollments set status = 'TRANSFERRED_OUT', left_on = '2083-01-10' where student_id = "
                    + student);
            s.executeUpdate("update students set school_id = " + schoolB + " where id = " + student);
            s.executeUpdate("insert into enrollments (student_id, class_id, school_id, enrolled_on) select " + student
                    + ", id, " + schoolB + ", '2083-01-11' from classes where name = 'trf-" + schoolB + "'");
            s.executeUpdate("update student_transfers set status = 'ACCEPTED', decided_at = now(), to_enrollment_id = "
                    + "(select id from enrollments where student_id = " + student + " and status = 'ACTIVE') "
                    + "where student_id = " + student);
        }
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("set role " + APP_ROLE);
            // school B now sees the student and the rows that follow the student; school A's own enrollment and the
            // exam sat from school A stay readable to school A
            s.execute("select set_config('app.school_ids', '" + schoolB + "', false)");
            assertThat(scalar(s, students) + scalar(s, prior) + scalar(s, exams) + scalar(s, certificates)).isEqualTo(4);
            s.execute("select set_config('app.school_ids', '" + schoolA + "', false)");
            assertThat(scalar(s, students) + scalar(s, prior) + scalar(s, certificates)).isZero();
            assertThat(scalar(s, exams)).isEqualTo(1);
            assertThat(scalar(s, "select count(*) from enrollments where student_id = " + student)).isEqualTo(1);
        }
    }

    @Test
    void trigramExtensionIsInstalled() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            assertThat(scalar(s, "select count(*) from pg_extension where extname = 'pg_trgm'")).isEqualTo(1);
        }
    }
}
