package kh.sms.people.application;

import static kh.sms.people.application.StudentService.blankToNull;
import static kh.sms.people.application.StudentService.fieldError;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보호자: 학생과 연결(관계, 주 연락처 1명), 형제가 한 보호자를 공유.
 * Guardians: linked to students with a relationship; a student has at most one main contact (BR-005);
 * siblings share one guardian record.
 */
// req: FR-STU-004, BR-005, API-STU-06..09
@Service
public class GuardianService {

    /** 관계. Relationships (V63 check constraint). */
    public static final Set<String> RELATIONSHIPS = Set.of("FATHER", "MOTHER", "GRANDPARENT", "SIBLING", "GUARDIAN",
            "OTHER");

    /**
     * 학생의 보호자.
     * A guardian of a student.
     *
     * @param id           guardian ID
     * @param nameKh       Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param phone        phone
     * @param occupation   occupation
     * @param relationship relationship to the student
     * @param primary      main contact
     * @param hasLogin     has a parent login
     * @param version      version for optimistic locking
     */
    public record LinkedGuardian(String id, String nameKh, String nameLatin, String gender, String phone,
            String occupation, String relationship, boolean primary, boolean hasLogin, int version) {
    }

    /**
     * 보호자 값 (수정 시 null = 그대로).
     * Guardian values ({@code null} keeps a value on update).
     *
     * @param nameKh     Khmer name
     * @param nameLatin  Latin name
     * @param gender     M / F
     * @param phone      phone
     * @param occupation occupation
     */
    public record GuardianValues(String nameKh, String nameLatin, String gender, String phone, String occupation) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final StudentService students;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc     JDBC client
     * @param guard    access guard
     * @param audit    audit log
     * @param students students (school lookup)
     */
    public GuardianService(JdbcClient jdbc, AccessGuard guard, AuditService audit, StudentService students) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.students = students;
    }

    /**
     * 학생의 보호자 목록 (주 연락처 먼저).
     * Guardians of a student, main contact first.
     *
     * @param studentId student
     * @return guardians
     */
    // req: API-STU-06
    @Transactional(readOnly = true)
    public List<LinkedGuardian> list(long studentId) {
        guard.requireSchool(StudentService.STUDENT_VIEW, students.schoolOf(studentId));
        return linked(studentId);
    }

    /**
     * 보호자 연결 (기존 보호자 ID 또는 새 보호자 정보).
     * Links an existing guardian (by ID, must be visible to the caller) or a new one to the student.
     *
     * @param studentId    student
     * @param guardianId   existing guardian or {@code null}
     * @param values       new guardian's values (when {@code guardianId} is null)
     * @param relationship relationship
     * @param primary      make this the main contact
     * @return the student's guardians
     */
    // req: API-STU-07, FR-STU-004, BR-005
    @Transactional
    public List<LinkedGuardian> link(long studentId, Long guardianId, GuardianValues values, String relationship,
            boolean primary) {
        long schoolId = students.schoolOf(studentId);
        guard.requireSchool(StudentService.STUDENT_EDIT, schoolId);
        if (relationship == null || !RELATIONSHIPS.contains(relationship)) {
            throw fieldError("relationship", FieldErrorCode.INVALID_VALUE);
        }
        long id;
        if (guardianId != null) {
            id = guardianId;
            requireGuardianVisible(id);
            if (jdbc.sql("select count(*) from student_guardians where student_id = ? and guardian_id = ?")
                    .param(studentId).param(id).query(Integer.class).single() > 0) {
                throw new ApiException(ErrorCode.GUARDIAN_ALREADY_LINKED);
            }
        } else {
            if (values == null || values.nameKh() == null || values.nameKh().isBlank()) {
                throw fieldError("nameKh", FieldErrorCode.REQUIRED);
            }
            id = insertGuardian(schoolId, values);
        }
        if (primary && jdbc.sql("select count(*) from student_guardians where student_id = ? and is_primary")
                .param(studentId).query(Integer.class).single() > 0) {
            throw new ApiException(ErrorCode.PRIMARY_GUARDIAN_EXISTS);
        }
        try {
            jdbc.sql("insert into student_guardians (student_id, guardian_id, relationship, is_primary) values (?, ?, ?, ?)")
                    .param(studentId).param(id).param(relationship).param(primary).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // Two people linked at the same moment: the unique index decided (BR-005).
            throw new ApiException(primary ? ErrorCode.PRIMARY_GUARDIAN_EXISTS : ErrorCode.GUARDIAN_ALREADY_LINKED);
        }
        audit.record(AuditEntry.of("INSERT", "student_guardians", studentId, schoolId, null,
                Map.of("guardianId", id, "relationship", relationship, "primary", primary)));
        return linked(studentId);
    }

    /**
     * 보호자 연결 해제 (보호자 기록은 유지).
     * Unlinks a guardian; the guardian record stays (siblings may use it).
     *
     * @param studentId  student
     * @param guardianId guardian
     */
    // req: API-STU-08
    @Transactional
    public void unlink(long studentId, long guardianId) {
        long schoolId = students.schoolOf(studentId);
        guard.requireSchool(StudentService.STUDENT_EDIT, schoolId);
        int rows = jdbc.sql("delete from student_guardians where student_id = ? and guardian_id = ?")
                .param(studentId).param(guardianId).update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        audit.record(AuditEntry.of("DELETE", "student_guardians", studentId, schoolId,
                Map.of("guardianId", guardianId), null));
    }

    /**
     * 보호자 수정 (버전 확인). 보호자가 연결된 학생 중 하나라도 편집 범위 안이어야 함.
     * Updates a guardian with optimistic locking; the caller needs STUDENT_EDIT for the registering school or
     * for a school of one of the guardian's students.
     *
     * @param guardianId guardian
     * @param version    version the client saw
     * @param v          new values
     * @return the guardian as seen from one of the caller's students
     */
    // req: API-STU-09
    @Transactional
    public GuardianValues update(long guardianId, int version, GuardianValues v) {
        requireGuardianVisible(guardianId);
        GuardianValues before = values(guardianId);
        int rows = jdbc.sql("""
                        update guardians set name_kh = ?, name_latin = ?, gender = ?, phone = ?, occupation = ?,
                               version = version + 1, updated_at = current_timestamp
                        where id = ? and version = ?""")
                .param(v.nameKh() != null ? v.nameKh().trim() : before.nameKh())
                .param(v.nameLatin() != null ? blankToNull(v.nameLatin()) : before.nameLatin())
                .param(v.gender() != null ? blankToNull(v.gender()) : before.gender())
                .param(v.phone() != null ? blankToNull(v.phone()) : before.phone())
                .param(v.occupation() != null ? blankToNull(v.occupation()) : before.occupation())
                .param(guardianId).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        GuardianValues after = values(guardianId);
        Map<String, Object> oldData = new LinkedHashMap<>();
        Map<String, Object> newData = new LinkedHashMap<>();
        compare("nameKh", before.nameKh(), after.nameKh(), oldData, newData);
        compare("nameLatin", before.nameLatin(), after.nameLatin(), oldData, newData);
        compare("gender", before.gender(), after.gender(), oldData, newData);
        compare("phone", mask(before.phone()), mask(after.phone()), oldData, newData);
        compare("occupation", before.occupation(), after.occupation(), oldData, newData);
        if (!newData.isEmpty()) {
            audit.record(AuditEntry.of("UPDATE", "guardians", guardianId, registeredSchool(guardianId), oldData,
                    newData));
        }
        return after;
    }

    // ------------------------------------------------------------------------------------------------

    private long insertGuardian(long schoolId, GuardianValues v) {
        if (v.gender() != null && !StudentService.GENDERS.contains(v.gender())) {
            throw fieldError("gender", FieldErrorCode.INVALID_VALUE);
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into guardians (name_kh, name_latin, gender, phone, occupation, registered_school_id)
                        values (?, ?, ?, ?, ?, ?)""")
                .param(v.nameKh().trim()).param(blankToNull(v.nameLatin())).param(blankToNull(v.gender()))
                .param(blankToNull(v.phone())).param(blankToNull(v.occupation())).param(schoolId)
                .update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        audit.record(AuditEntry.of("INSERT", "guardians", id, schoolId, null,
                Map.of("nameKh", v.nameKh().trim(), "phone", String.valueOf(mask(v.phone())))));
        return id;
    }

    private List<LinkedGuardian> linked(long studentId) {
        return jdbc.sql("""
                        select g.id, g.name_kh, g.name_latin, g.gender, g.phone, g.occupation, sg.relationship,
                               sg.is_primary, g.user_id, g.version
                        from student_guardians sg join guardians g on g.id = sg.guardian_id
                        where sg.student_id = ? order by sg.is_primary desc, g.id""")
                .param(studentId)
                .query((rs, n) -> new LinkedGuardian(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBoolean(8),
                        rs.getObject(9) != null, rs.getInt(10)))
                .list();
    }

    /** Visible: registered by a school in the caller's STUDENT_EDIT scope, or linked to such a student. */
    private void requireGuardianVisible(long guardianId) {
        List<Long> schools = jdbc.sql("""
                        select registered_school_id from guardians where id = ?
                        union select s.school_id from student_guardians sg join students s on s.id = sg.student_id
                        where sg.guardian_id = ?""")
                .param(guardianId).param(guardianId).query(Long.class).list();
        if (schools.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        for (Long school : schools) {
            try {
                guard.requireSchool(StudentService.STUDENT_EDIT, school);
                return;
            } catch (ApiException e) {
                if (e.code() == ErrorCode.FORBIDDEN) {
                    throw e;
                }
            }
        }
        throw new ApiException(ErrorCode.NOT_FOUND);
    }

    private GuardianValues values(long guardianId) {
        return jdbc.sql("select name_kh, name_latin, gender, phone, occupation from guardians where id = ?")
                .param(guardianId)
                .query((rs, n) -> new GuardianValues(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private Long registeredSchool(long guardianId) {
        return jdbc.sql("select registered_school_id from guardians where id = ?").param(guardianId)
                .query(Long.class).single();
    }

    private static String mask(String phone) {
        return phone == null ? null : kh.sms.shared.logging.PiiMask.maskPhone(phone);
    }

    private static void compare(String key, Object before, Object after, Map<String, Object> oldData,
            Map<String, Object> newData) {
        if (!Objects.equals(before, after)) {
            oldData.put(key, before);
            newData.put(key, after);
        }
    }
}
