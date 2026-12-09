package kh.sms.people.application;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.auth.application.TemporaryPasswords;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보호자·학생 로그인 만들기.
 * Creates logins for families: a parent login for a guardian (API-STU-10) and a student login for an
 * upper-secondary student (grades 10–12 only, AMB-004). The login gets a temporary password that must be changed
 * at first login (as for staff), the role PARENT or STUDENT (scope SELF: the family rules decide what it sees),
 * and is linked to the guardian / student. Staff with {@code STUDENT_EDIT} for the school do it; audited.
 */
// req: API-STU-10, FR-PAR-002, FR-PAR-003, AMB-004, BR-051, S5-T07
@Service
public class FamilyAccountService {

    /**
     * 만든 로그인.
     * The new login; the temporary password is shown once.
     *
     * @param userId            user
     * @param username          username
     * @param temporaryPassword temporary password (must be changed at first login)
     */
    public record NewLogin(String userId, String username, String temporaryPassword) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final GuardianService guardians;
    private final StudentService students;
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final AuditService audit;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc      JDBC client
     * @param guard     access guard
     * @param guardians guardian access check
     * @param students  student's school
     * @param accounts  users
     * @param passwords password hashing
     * @param audit     audit log
     */
    public FamilyAccountService(JdbcClient jdbc, AccessGuard guard, GuardianService guardians, StudentService students,
            AccountRepository accounts, PasswordEncoder passwords, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.guardians = guardians;
        this.students = students;
        this.accounts = accounts;
        this.passwords = passwords;
        this.audit = audit;
    }

    /**
     * 보호자 로그인 만들기.
     * Creates a parent login for a guardian.
     *
     * @param guardianId guardian
     * @param username   username, or {@code null} for {@code p<guardianId>}
     * @return the login with its temporary password
     */
    // req: API-STU-10, FR-PAR-002
    @Transactional
    public NewLogin guardianLogin(long guardianId, String username) {
        guardians.requireGuardianVisible(guardianId);
        Object[] g = jdbc.sql("select name_kh, phone, user_id, registered_school_id from guardians where id = ?")
                .param(guardianId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3), rs.getLong(4)})
                .single();
        if (g[2] != null) {
            throw new ApiException(ErrorCode.ACCOUNT_EXISTS);
        }
        // S5-T13 (security review F1): the login opens every linked child's data, so the caller must manage the
        // students of every school those children attend — a clerk of school A cannot take over a parent whose
        // other child is at school B (404 as for anything outside the scope)
        for (long school : jdbc.sql("""
                        select distinct s.school_id from student_guardians sg join students s on s.id = sg.student_id
                        where sg.guardian_id = ?""").param(guardianId).query(Long.class).list()) {
            guard.requireSchool(StudentService.STUDENT_EDIT, school);
        }
        String name = username == null || username.isBlank() ? "p" + guardianId : username.strip();
        Created user = newUser(name, (String) g[0], (String) g[1], "PARENT");
        // only if still without a login: two staff at once cannot leave a second working account (review M3)
        if (jdbc.sql("""
                        update guardians set user_id = ?, version = version + 1, updated_at = current_timestamp
                        where id = ? and user_id is null""").param(user.userId()).param(guardianId).update() == 0) {
            throw new ApiException(ErrorCode.ACCOUNT_EXISTS);
        }
        record(user.userId(), name, "PARENT", "guardianId", guardianId, (Long) g[3]);
        return new NewLogin(String.valueOf(user.userId()), name, user.temporaryPassword());
    }

    /**
     * 학생 로그인 만들기 (10–12학년).
     * Creates a student login; only for a student currently in grade 10, 11 or 12 (AMB-004).
     *
     * @param studentId student
     * @param username  username, or {@code null} for the student code in lower case
     * @return the login with its temporary password
     */
    // req: FR-PAR-003, AMB-004
    @Transactional
    public NewLogin studentLogin(long studentId, String username) {
        long school = students.schoolOf(studentId);
        guard.requireSchool(StudentService.STUDENT_EDIT, school);
        Object[] s = jdbc.sql("select name_kh, student_code, user_id from students where id = ?").param(studentId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3)}).single();
        if (s[2] != null) {
            throw new ApiException(ErrorCode.ACCOUNT_EXISTS);
        }
        // the current class (ix_enrollments_student) must be upper secondary
        boolean upper = jdbc.sql("""
                        select count(*) from enrollments e join classes c on c.id = e.class_id
                        join academic_years y on y.id = c.academic_year_id
                        where e.student_id = ? and e.status = 'ACTIVE' and y.is_current and c.grade_id between 10 and 12""")
                .param(studentId).query(Long.class).single() > 0;
        if (!upper) {
            throw new ApiException(ErrorCode.STUDENT_LOGIN_NOT_ALLOWED);
        }
        String name = username == null || username.isBlank()
                ? ((String) s[1]).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "") : username.strip();
        Created user = newUser(name, (String) s[0], null, "STUDENT");
        if (jdbc.sql("""
                        update students set user_id = ?, version = version + 1, updated_at = current_timestamp
                        where id = ? and user_id is null""").param(user.userId()).param(studentId).update() == 0) {
            throw new ApiException(ErrorCode.ACCOUNT_EXISTS);   // made by someone else just now (review M3)
        }
        record(user.userId(), name, "STUDENT", "studentId", studentId, school);
        return new NewLogin(String.valueOf(user.userId()), name, user.temporaryPassword());
    }

    private record Created(long userId, String temporaryPassword) {
    }

    private Created newUser(String username, String displayName, String phone, String role) {
        if (accounts.usernameTaken(username)) {
            throw new ApiException(ErrorCode.USERNAME_TAKEN);
        }
        String temporary = TemporaryPasswords.generate();
        long userId = accounts.insert(username, passwords.encode(temporary), displayName, phone, null, "km");
        jdbc.sql("insert into user_roles (user_id, role_id, scope_type) select ?, id, 'SELF' from roles where code = ?")
                .param(userId).param(role).update();
        return new Created(userId, temporary);
    }

    private void record(long userId, String username, String role, String linkKey, long linkId, long schoolId) {
        Map<String, Object> created = new LinkedHashMap<>();
        created.put("username", username);
        created.put("role", role);
        created.put(linkKey, linkId);
        audit.record(AuditEntry.of("INSERT", "users", userId, schoolId, null, created));
    }
}
