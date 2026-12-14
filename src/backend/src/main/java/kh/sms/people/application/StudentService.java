package kh.sms.people.application;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.db.Like;
import kh.sms.shared.db.SystemReads;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.ColumnCrypto;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 학생: 평생 하나의 기록, 임시 번호(TMP-) → 공식 번호, 중복 경고, 민감 정보(암호화, 권한 필요).
 * Students: one lifelong record per child. A student without an official ID gets a temporary {@code TMP-} code
 * that is later replaced (history kept). Creating a student with the same Khmer name and date of birth as a
 * student the caller can see needs confirmation. Class S fields (ethnicity, disability, ID Poor) are stored
 * encrypted (AES-256-GCM, bound to the student ID) and are read or written only with STUDENT_SENSITIVE_VIEW;
 * every read of them is audited.
 */
// req: FR-STU-001/002/004/008, BR-001, BR-003, BR-009, BR-053, API-STU-01, API-STU-03..05, ADR-004 §2.1
@Service
public class StudentService {

    static final String STUDENT_VIEW = "STUDENT_VIEW";
    static final String STUDENT_EDIT = "STUDENT_EDIT";
    static final String SENSITIVE = "STUDENT_SENSITIVE_VIEW";
    static final String TEMP_PREFIX = "TMP-";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    /**
     * 민감 정보 (S 등급).
     * Class S fields.
     *
     * @param ethnicity      ethnic group (free text / code)
     * @param hasDisability  has a disability
     * @param disabilityNote note
     * @param isIdPoor       ID Poor household
     * @param idPoorLevel    1 or 2
     * @param idPoorNumber   ID Poor card number
     */
    public record Sensitive(String ethnicity, Boolean hasDisability, String disabilityNote, Boolean isIdPoor,
            Integer idPoorLevel, String idPoorNumber) {
    }

    /**
     * 목록 행.
     * List row.
     *
     * @param id          student ID
     * @param studentCode official or temporary code
     * @param temporary   code is temporary
     * @param nameKh      Khmer name
     * @param nameLatin   Latin name
     * @param gender      M / F
     * @param dateOfBirth date of birth
     * @param classId     current class, if enrolled
     * @param className   current class name
     * @param gradeId     current grade
     */
    public record StudentRow(String id, String studentCode, boolean temporary, String nameKh, String nameLatin,
            String gender, String dateOfBirth, String classId, String className, Integer gradeId) {
    }

    /**
     * 번호 변경 이력.
     * A change of student code.
     *
     * @param oldCode   previous code
     * @param newCode   new code
     * @param changedAt when
     */
    public record CodeChange(String oldCode, String newCode, String changedAt) {
    }

    /**
     * 학생 상세.
     * Student details.
     *
     * @param id               ID
     * @param studentCode      code
     * @param temporary        code is temporary
     * @param schoolId         current school
     * @param nameKh           Khmer name
     * @param nameLatin        Latin name
     * @param gender           M / F
     * @param dateOfBirth      date of birth
     * @param placeOfBirth     place of birth
     * @param communeId        commune of the address
     * @param village          village
     * @param addressDetail    house / street
     * @param classId          current class
     * @param className        current class name
     * @param gradeId          current grade
     * @param sensitiveVisible the caller may see class S fields
     * @param sensitive        class S fields ({@code null} when hidden or never set)
     * @param codeChanges      code history
     * @param version          version for optimistic locking
     * @param hasLogin         the student has a login (FR-PAR-003)
     */
    public record StudentDetail(String id, String studentCode, boolean temporary, String schoolId, String nameKh,
            String nameLatin, String gender, String dateOfBirth, String placeOfBirth, String communeId,
            String village, String addressDetail, String classId, String className, Integer gradeId,
            boolean sensitiveVisible, Sensitive sensitive, List<CodeChange> codeChanges, int version,
            boolean hasLogin) {
    }

    /**
     * 생성·수정 값 (수정 시 null = 그대로).
     * Values ({@code null} keeps the current value on update).
     *
     * @param studentCode   official code; empty on create = a temporary code is made
     * @param nameKh        Khmer name
     * @param nameLatin     Latin name
     * @param gender        M / F
     * @param dateOfBirth   date of birth
     * @param placeOfBirth  place of birth
     * @param communeId     commune
     * @param village       village
     * @param addressDetail house / street
     * @param sensitive     class S fields (replaces all of them when given)
     */
    public record StudentValues(String studentCode, String nameKh, String nameLatin, String gender,
            LocalDate dateOfBirth, String placeOfBirth, Long communeId, String village, String addressDetail,
            Sensitive sensitive) {
    }

    /**
     * 목록 필터.
     * List filter.
     *
     * @param gradeId       grade of the current class
     * @param classId       current class
     * @param gender        M / F
     * @param q             part of a name, or the exact code
     * @param temporaryOnly only students still on a temporary code (FR-STU-008)
     */
    public record Filter(Integer gradeId, Long classId, String gender, String q, boolean temporaryOnly) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final ColumnCrypto crypto;
    private final SystemReads system;
    private final JsonMapper json = JsonMapper.builder().build();
    private final SecureRandom random = new SecureRandom();

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc   JDBC client
     * @param guard  access guard
     * @param audit  audit log
     * @param crypto column encryption
     * @param system nationwide counts (student code uniqueness)
     */
    public StudentService(JdbcClient jdbc, AccessGuard guard, AuditService audit, ColumnCrypto crypto,
            SystemReads system) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.crypto = crypto;
        this.system = system;
    }

    /**
     * 학교 학생 목록 (현재 학교 기준, keyset).
     * Students whose current school is the school, keyset-paged; filters on the current class.
     *
     * @param schoolId school
     * @param filter   filter
     * @param cursor   cursor
     * @param limit    page size
     * @return the page
     */
    // req: API-STU-01, FR-STU-005, FR-STU-008
    @Transactional(readOnly = true)
    public PageResponse<StudentRow> list(long schoolId, Filter filter, String cursor, Integer limit) {
        guard.requireSchool(STUDENT_VIEW, schoolId);
        int size = Cursor.limit(limit);
        List<Object> params = new ArrayList<>(List.of(schoolId, Cursor.decode(cursor)));
        StringBuilder sql = new StringBuilder("""
                select s.id, s.student_code, s.name_kh, s.name_latin, s.gender, s.date_of_birth, c.id, c.name,
                       c.grade_id
                from students s
                left join enrollments e on e.student_id = s.id and e.status = 'ACTIVE'
                left join classes c on c.id = e.class_id
                where s.school_id = ? and s.id > ?""");
        if (filter.gradeId() != null) {
            sql.append(" and c.grade_id = ?");
            params.add(filter.gradeId());
        }
        if (filter.classId() != null) {
            sql.append(" and c.id = ?");
            params.add(filter.classId());
        }
        if (filter.gender() != null && !filter.gender().isBlank()) {
            sql.append(" and s.gender = ?");
            params.add(filter.gender());
        }
        if (filter.temporaryOnly()) {
            sql.append(" and s.student_code like 'TMP-%'");
        }
        if (filter.q() != null && filter.q().length() >= 2) {
            sql.append(" and (s.name_kh like ? or s.name_latin ilike ? or s.student_code = ?)");
            params.add(Like.contains(filter.q()));
            params.add(Like.contains(filter.q()));
            params.add(filter.q().toUpperCase(Locale.ROOT));
        }
        sql.append(" order by s.id limit ?");
        params.add(size + 1);
        List<StudentRow> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new StudentRow(rs.getString(1), rs.getString(2),
                        rs.getString(2).startsWith(TEMP_PREFIX), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getDate(6).toLocalDate().toString(), rs.getString(7), rs.getString(8),
                        (Integer) rs.getObject(9, Integer.class)))
                .list();
        return Cursor.page(rows, size, r -> Long.parseLong(r.id()));
    }

    /**
     * 학생 상세. 민감 정보는 권한이 있을 때만 (읽기 감사).
     * Student details; class S fields only with STUDENT_SENSITIVE_VIEW for the school (the read is audited).
     *
     * @param studentId student
     * @return details
     */
    // req: API-STU-03, BR-053, ADR-004 §2.1, ADR-005
    @Transactional
    public StudentDetail get(long studentId) {
        long schoolId = schoolOf(studentId);
        guard.requireSchool(STUDENT_VIEW, schoolId);
        boolean sensitive = mayUseSensitive(schoolId);
        StudentDetail detail = detail(studentId, sensitive);
        if (sensitive && detail.sensitive() != null) {
            audit.record(new AuditEntry("READ_SENSITIVE", "students", studentId, schoolId, null, null, null));
        }
        return detail;
    }

    /**
     * 학생 생성. 공식 번호가 없으면 임시 번호, 같은 이름+생년월일이 보이면 확인 필요.
     * Creates a student in the school. Without an official code a temporary {@code TMP-} code is made. When a
     * student with the same Khmer name and date of birth is visible to the caller, the request fails with
     * {@code POSSIBLE_DUPLICATE_STUDENT} unless {@code confirmDuplicate} is true.
     *
     * @param schoolId         school
     * @param v                values
     * @param confirmDuplicate create even when a possible duplicate exists
     * @return the student
     */
    // req: API-STU-04, FR-STU-001, BR-001, BR-003, BR-009
    @Transactional
    public StudentDetail create(long schoolId, StudentValues v, boolean confirmDuplicate) {
        guard.requireSchool(STUDENT_EDIT, schoolId);
        requireActiveSchool(schoolId);
        if (v.sensitive() != null && !mayUseSensitive(schoolId)) {
            throw new ApiException(ErrorCode.SENSITIVE_DATA_FORBIDDEN);
        }
        validateCommune(v.communeId());
        if (!confirmDuplicate) {
            jdbc.sql("select student_code from students where name_kh = ? and date_of_birth = ? order by id")
                    .param(v.nameKh().trim()).param(v.dateOfBirth()).query(String.class).list().stream().findFirst()
                    .ifPresent(code -> {
                        throw new ApiException(ErrorCode.POSSIBLE_DUPLICATE_STUDENT, Map.of("studentCode", code));
                    });
        }
        String code = v.studentCode() == null || v.studentCode().isBlank() ? newTemporaryCode()
                : officialCode(v.studentCode(), null);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into students (student_code, school_id, name_kh, name_latin, gender, date_of_birth,
                                              place_of_birth, commune_id, village, address_detail)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .param(code).param(schoolId).param(v.nameKh().trim()).param(blankToNull(v.nameLatin()))
                .param(v.gender()).param(v.dateOfBirth()).param(blankToNull(v.placeOfBirth())).param(v.communeId())
                .param(blankToNull(v.village())).param(blankToNull(v.addressDetail()))
                .update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        if (v.sensitive() != null) {
            writeSensitive(id, v.sensitive());
        }
        StudentDetail created = detail(id, false);
        Map<String, Object> data = snapshot(created);
        data.put("sensitiveSet", v.sensitive() != null);
        audit.record(AuditEntry.of("INSERT", "students", id, schoolId, null, data));
        return detail(id, mayUseSensitive(schoolId));
    }

    /**
     * 학생 수정 (버전 확인). 번호 변경은 이력에 남김.
     * Updates a student with optimistic locking. A code change (temporary → official, or a correction) is kept
     * in {@code student_code_changes}; a new code may never be temporary.
     *
     * @param studentId student
     * @param version   version the client saw
     * @param v         values ({@code null} = keep)
     * @return the student
     */
    // req: API-STU-05, FR-STU-002, FR-STU-008
    @Transactional
    public StudentDetail update(long studentId, int version, StudentValues v) {
        long schoolId = schoolOf(studentId);
        guard.requireSchool(STUDENT_EDIT, schoolId);
        boolean sensitiveAllowed = mayUseSensitive(schoolId);
        if (v.sensitive() != null && !sensitiveAllowed) {
            throw new ApiException(ErrorCode.SENSITIVE_DATA_FORBIDDEN);
        }
        if (v.communeId() != null) {
            validateCommune(v.communeId());
        }
        StudentDetail before = detail(studentId, false);
        String code = before.studentCode();
        if (v.studentCode() != null && !v.studentCode().isBlank()
                && !v.studentCode().trim().toUpperCase(Locale.ROOT).equals(before.studentCode())) {
            code = officialCode(v.studentCode(), studentId);
        }
        int rows = jdbc.sql("""
                        update students set student_code = ?, name_kh = ?, name_latin = ?, gender = ?,
                               date_of_birth = ?, place_of_birth = ?, commune_id = ?, village = ?, address_detail = ?,
                               version = version + 1, updated_at = current_timestamp
                        where id = ? and version = ?""")
                .param(code)
                .param(v.nameKh() != null ? v.nameKh().trim() : before.nameKh())
                .param(v.nameLatin() != null ? blankToNull(v.nameLatin()) : before.nameLatin())
                .param(v.gender() != null ? v.gender() : before.gender())
                .param(v.dateOfBirth() != null ? v.dateOfBirth() : LocalDate.parse(before.dateOfBirth()))
                .param(v.placeOfBirth() != null ? blankToNull(v.placeOfBirth()) : before.placeOfBirth())
                .param(v.communeId() != null ? v.communeId()
                        : before.communeId() == null ? null : Long.valueOf(before.communeId()))
                .param(v.village() != null ? blankToNull(v.village()) : before.village())
                .param(v.addressDetail() != null ? blankToNull(v.addressDetail()) : before.addressDetail())
                .param(studentId).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        if (!code.equals(before.studentCode())) {
            jdbc.sql("insert into student_code_changes (student_id, old_code, new_code, changed_by) values (?, ?, ?, ?)")
                    .param(studentId).param(before.studentCode()).param(code)
                    .param(CurrentUsers.require().userId()).update();
        }
        if (v.sensitive() != null) {
            writeSensitive(studentId, v.sensitive());
        }
        StudentDetail after = detail(studentId, false);
        Map<String, Object> b = snapshot(before);
        Map<String, Object> a = snapshot(after);
        Map<String, Object> oldData = new LinkedHashMap<>();
        Map<String, Object> newData = new LinkedHashMap<>();
        a.forEach((k, value) -> {
            if (!Objects.equals(b.get(k), value)) {
                oldData.put(k, b.get(k));
                newData.put(k, value);
            }
        });
        if (v.sensitive() != null) {
            newData.put("sensitiveChanged", true);   // never the values themselves (ADR-004 §2.1)
        }
        if (!newData.isEmpty()) {
            audit.record(AuditEntry.of("UPDATE", "students", studentId, schoolId, oldData, newData));
        }
        return detail(studentId, sensitiveAllowed);
    }

    // ------------------------------------------------------------------------------------------------

    /**
     * 학생의 현재 학교 (보이지 않으면 NOT_FOUND).
     * The student's current school; {@code NOT_FOUND} when the row is not visible.
     *
     * @param studentId student
     * @return school ID
     */
    long schoolOf(long studentId) {
        return jdbc.sql("select school_id from students where id = ?").param(studentId).query(Long.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private boolean mayUseSensitive(long schoolId) {
        CurrentUser user = CurrentUsers.require();
        if (!user.has(SENSITIVE)) {
            return false;
        }
        AccessScope scope = guard.scopeFor(SENSITIVE);
        try {
            guard.requireSchoolInScope(scope, schoolId);
            return true;
        } catch (ApiException e) {
            return false;
        }
    }

    private void writeSensitive(long studentId, Sensitive s) {
        if (s.idPoorLevel() != null && s.idPoorLevel() != 1 && s.idPoorLevel() != 2) {
            throw fieldError("sensitive.idPoorLevel", FieldErrorCode.INVALID_VALUE);
        }
        boolean empty = s.ethnicity() == null && s.hasDisability() == null && s.disabilityNote() == null
                && s.isIdPoor() == null && s.idPoorLevel() == null && s.idPoorNumber() == null;
        if (empty) {
            jdbc.sql("update students set sensitive_enc = null, sensitive_key_id = null where id = ?")
                    .param(studentId).update();
            return;
        }
        ColumnCrypto.Sealed sealed = crypto.encrypt(json.writeValueAsString(s), aad(studentId));
        jdbc.sql("update students set sensitive_enc = ?, sensitive_key_id = ? where id = ?")
                .param(sealed.value()).param(sealed.keyId()).param(studentId).update();
    }

    /**
     * 민감 정보 복호화 (시스템 작업용: 보고서의 ID Poor·장애 집계).
     * Decrypts a student's class S fields already read by the caller — for system jobs that count ID Poor and
     * disability (the nightly report refresh). Nothing is logged; the caller keeps only counts.
     *
     * @param studentId student (part of the authenticated data)
     * @param value     {@code students.sensitive_enc}
     * @param keyId     {@code students.sensitive_key_id}
     * @return the fields, or {@code null} when none
     */
    // req: BR-060, ADR-004, S7-T07
    public Sensitive decodeSensitive(long studentId, byte[] value, Integer keyId) {
        return readSensitive(studentId, value, keyId);
    }

    private Sensitive readSensitive(long studentId, byte[] value, Integer keyId) {
        if (value == null || keyId == null) {
            return null;
        }
        return json.readValue(crypto.decrypt(keyId, value, aad(studentId)), Sensitive.class);
    }

    private static String aad(long studentId) {
        return "students.sensitive:" + studentId;
    }

    StudentDetail detail(long studentId, boolean withSensitive) {
        List<CodeChange> changes = jdbc.sql("""
                        select old_code, new_code, changed_at from student_code_changes where student_id = ?
                        order by changed_at, id""")
                .param(studentId)
                .query((rs, n) -> new CodeChange(rs.getString(1), rs.getString(2),
                        rs.getTimestamp(3).toInstant().toString()))
                .list();
        return jdbc.sql("""
                        select s.id, s.student_code, s.school_id, s.name_kh, s.name_latin, s.gender, s.date_of_birth,
                               s.place_of_birth, s.commune_id, s.village, s.address_detail, c.id, c.name, c.grade_id,
                               s.sensitive_enc, s.sensitive_key_id, s.version, s.user_id
                        from students s
                        left join enrollments e on e.student_id = s.id and e.status = 'ACTIVE'
                        left join classes c on c.id = e.class_id
                        where s.id = ?""")
                .param(studentId)
                .query((rs, n) -> new StudentDetail(rs.getString(1), rs.getString(2),
                        rs.getString(2).startsWith(TEMP_PREFIX), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getDate(7).toLocalDate().toString(), rs.getString(8), rs.getString(9),
                        rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13),
                        (Integer) rs.getObject(14, Integer.class), withSensitive,
                        withSensitive ? readSensitive(studentId, rs.getBytes(15),
                                (Integer) rs.getObject(16, Integer.class)) : null,
                        changes, rs.getInt(17), rs.getObject(18) != null))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** Official code: upper-case, matches the setting, never TMP-, unique. */
    private String officialCode(String raw, Long exceptStudentId) {
        String code = raw.trim().toUpperCase(Locale.ROOT);
        String pattern = jdbc.sql("select setting_value from system_settings where setting_key = 'student_code_pattern'")
                .query(String.class).optional().orElse("^[0-9A-Za-z-]{4,30}$");
        if (code.startsWith(TEMP_PREFIX) || !Pattern.matches(pattern, code)) {
            throw fieldError("studentCode", FieldErrorCode.INVALID_FORMAT);
        }
        requireUniqueCode(code, exceptStudentId);
        return code;
    }

    private void requireUniqueCode(String code, Long exceptStudentId) {
        // Unique nationwide: count across schools (row-level security would hide another school's row; only a
        // number leaves the system read). The unique constraint stays the final guard.
        int n = system.read(() -> jdbc.sql("select count(*) from students where student_code = ? and id <> ?")
                .param(code).param(exceptStudentId == null ? -1L : exceptStudentId).query(Integer.class).single());
        if (n > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "studentCode", "value", code));
        }
    }

    /**
     * 임시 번호 생성 (TMP- + 8자리, 혼동 문자 제외).
     * A new temporary code: {@code TMP-} and eight characters without look-alikes (0/O, 1/I).
     *
     * @return the code
     */
    // req: BR-009, FR-STU-008
    String newTemporaryCode() {
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder sb = new StringBuilder(TEMP_PREFIX);
            for (int i = 0; i < 8; i++) {
                sb.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
            }
            String code = sb.toString();
            if (jdbc.sql("select count(*) from students where student_code = ?").param(code).query(Integer.class)
                    .single() == 0) {
                return code;
            }
        }
        throw new IllegalStateException("Could not create a unique temporary code");
    }

    private void validateCommune(Long communeId) {
        if (communeId != null && jdbc.sql("select count(*) from communes where id = ?").param(communeId)
                .query(Integer.class).single() == 0) {
            throw fieldError("communeId", FieldErrorCode.INVALID_VALUE);
        }
    }

    private void requireActiveSchool(long schoolId) {
        Boolean active = jdbc.sql("select is_active from schools where id = ?").param(schoolId).query(Boolean.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!active) {
            throw new ApiException(ErrorCode.SCHOOL_INACTIVE);
        }
    }

    private static Map<String, Object> snapshot(StudentDetail s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentCode", s.studentCode());
        m.put("nameKh", s.nameKh());
        m.put("nameLatin", s.nameLatin());
        m.put("gender", s.gender());
        m.put("dateOfBirth", s.dateOfBirth());
        m.put("placeOfBirth", s.placeOfBirth());
        m.put("communeId", s.communeId());
        m.put("village", s.village());
        m.put("addressDetail", s.addressDetail());
        return m;
    }

    static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    static final Set<String> GENDERS = Set.of("M", "F");
}
