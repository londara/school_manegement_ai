package kh.sms.people.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.auth.application.UserAdminService.RoleSpec;
import kh.sms.auth.application.UserAdminService.WithPassword;
import kh.sms.auth.application.UserAdminService;
import kh.sms.auth.security.PermissionVersions;
import kh.sms.classes.application.ClassService;
import kh.sms.shared.db.Like;
import kh.sms.shared.db.SystemReads;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 교직원: 기록, 학교 배치(이력 보존), 선택적 로그인.
 * Staff: records, school assignments with history (ended rows are kept), and an optional login.
 *
 * <p>Scope: a staff record is visible when its registering school or any of its assignments is inside the
 * caller's scope (the same rule as row-level security, V66). Ending an assignment also removes the person's
 * login roles at that school, so a transferred teacher loses access to the old school at once.
 */
// req: FR-ADM-004, API-STF-01..06, NFR-SEC-ACCESS, BR-050
@Service
public class StaffService {

    static final String STAFF_MANAGE = "STAFF_MANAGE";
    static final String STUDENT_VIEW = "STUDENT_VIEW";

    /** 직위. Positions (V63 check constraint). */
    public static final Set<String> POSITIONS = Set.of("DIRECTOR", "DEPUTY_DIRECTOR", "TEACHER", "ADMIN_STAFF",
            "LIBRARIAN", "OTHER");

    /**
     * 학교 교직원 목록 행 (현재 배치).
     * A current staff member of a school.
     *
     * @param assignmentId assignment ID
     * @param staffId      staff ID
     * @param staffCode    civil-servant ID
     * @param nameKh       Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param position     position
     * @param startDate    start of the assignment
     * @param hasLogin     the person has a login
     */
    public record StaffRow(String assignmentId, String staffId, String staffCode, String nameKh, String nameLatin,
            String gender, String position, String startDate, boolean hasLogin) {
    }

    /**
     * 배치 이력 1행.
     * One assignment (current or ended).
     *
     * @param id         assignment ID
     * @param schoolId   school
     * @param schoolName school's Khmer name
     * @param position   position
     * @param startDate  start
     * @param endDate    end ({@code null} = current)
     */
    public record Assignment(String id, String schoolId, String schoolName, String position, String startDate,
            String endDate) {
    }

    /**
     * 교직원 상세와 근무 이력.
     * Staff details with work history.
     *
     * @param id                 staff ID
     * @param staffCode          civil-servant ID
     * @param nameKh             Khmer name
     * @param nameLatin          Latin name
     * @param gender             M / F
     * @param dateOfBirth        date of birth
     * @param phone              phone
     * @param qualification      qualification
     * @param registeredSchoolId school that registered the record
     * @param userId             login user ID, if any
     * @param version            version for optimistic locking
     * @param assignments        work history, newest first
     */
    public record StaffDetail(String id, String staffCode, String nameKh, String nameLatin, String gender,
            String dateOfBirth, String phone, String qualification, String registeredSchoolId, String userId,
            int version, List<Assignment> assignments) {
    }

    /**
     * 교직원 생성·수정 값 (수정 시 null = 그대로).
     * Staff values ({@code null} keeps the current value on update).
     *
     * @param staffCode     civil-servant ID
     * @param nameKh        Khmer name
     * @param nameLatin     Latin name
     * @param gender        M / F
     * @param dateOfBirth   date of birth
     * @param phone         phone
     * @param qualification qualification
     */
    public record StaffValues(String staffCode, String nameKh, String nameLatin, String gender,
            LocalDate dateOfBirth, String phone, String qualification) {
    }

    /**
     * 선택적 로그인 생성 값.
     * Optional login created with the staff record.
     *
     * @param username username
     * @param roleCode school role (TEACHER, SCHOOL_ADMIN …)
     */
    public record LoginValues(String username, String roleCode) {
    }

    /**
     * 생성 결과 (로그인을 만들었으면 임시 비밀번호 포함).
     * The new staff record and, when a login was created, its temporary password (shown once).
     *
     * @param staff             staff
     * @param temporaryPassword temporary password or {@code null}
     */
    public record Created(StaffDetail staff, String temporaryPassword) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final UserAdminService users;
    private final PermissionVersions versions;
    private final SystemReads system;
    private final ClassService classes;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc     JDBC client
     * @param guard    access guard
     * @param audit    audit log
     * @param users    user administration (optional login)
     * @param versions permission versions (role removal on transfer)
     * @param system   nationwide lookups (staff code)
     * @param classes  classes (class lists show homeroom names: cleared on staff changes)
     */
    public StaffService(JdbcClient jdbc, AccessGuard guard, AuditService audit, UserAdminService users,
            PermissionVersions versions, SystemReads system, ClassService classes) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.users = users;
        this.versions = versions;
        this.system = system;
        this.classes = classes;
    }

    /**
     * 학교의 현재 교직원 (STAFF_MANAGE 또는 STUDENT_VIEW 범위).
     * Current staff of a school, keyset-paged; needs STAFF_MANAGE or STUDENT_VIEW for the school.
     *
     * @param schoolId school
     * @param position position filter
     * @param q        part of a name, or the exact staff code
     * @param cursor   cursor
     * @param limit    page size
     * @return the page
     */
    // req: API-STF-01
    @Transactional(readOnly = true)
    public PageResponse<StaffRow> list(long schoolId, String position, String q, String cursor, Integer limit) {
        // STAFF_MANAGE for this school, otherwise STUDENT_VIEW for it (a user may hold each at different schools)
        CurrentUser user = CurrentUsers.require();
        boolean manages = false;
        if (user.has(STAFF_MANAGE)) {
            try {
                guard.requireSchool(STAFF_MANAGE, schoolId);
                manages = true;
            } catch (ApiException e) {
                manages = false;
            }
        }
        if (!manages) {
            guard.requireSchool(STUDENT_VIEW, schoolId);
        }
        int size = Cursor.limit(limit);
        List<Object> params = new ArrayList<>(List.of(schoolId, Cursor.decode(cursor)));
        StringBuilder sql = new StringBuilder("""
                select ss.id, s.id, s.staff_code, s.name_kh, s.name_latin, s.gender, ss.position, ss.start_date,
                       s.user_id
                from school_staff ss join staff s on s.id = ss.staff_id
                where ss.school_id = ? and ss.end_date is null and ss.id > ?""");
        if (position != null && !position.isBlank()) {
            sql.append(" and ss.position = ?");
            params.add(position);
        }
        if (q != null && q.length() >= 2) {
            sql.append(" and (s.name_kh like ? or s.name_latin ilike ? or s.staff_code = ?)");
            params.add(Like.contains(q));
            params.add(Like.contains(q));
            params.add(q);
        }
        sql.append(" order by ss.id limit ?");
        params.add(size + 1);
        List<StaffRow> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new StaffRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getDate(8).toLocalDate().toString(),
                        rs.getObject(9) != null))
                .list();
        return Cursor.page(rows, size, r -> Long.parseLong(r.assignmentId()));
    }

    /**
     * 교직원 상세 (범위 밖이면 NOT_FOUND).
     * Staff details and work history; {@code NOT_FOUND} outside the caller's scope.
     *
     * @param staffId staff
     * @return details
     */
    // req: API-STF-02
    @Transactional(readOnly = true)
    public StaffDetail get(long staffId) {
        StaffDetail detail = detail(staffId);
        CurrentUser user = CurrentUsers.require();
        if (!String.valueOf(user.userId()).equals(detail.userId())) {
            requireVisible(guard.scopeOfAnyRole(), detail);
        }
        return detail;
    }

    /**
     * 교직원 생성 + 첫 배치 (+ 선택적 로그인).
     * Creates a staff record with its first assignment at the school, and optionally a login with a school role.
     *
     * @param schoolId  school
     * @param position  position
     * @param startDate first day
     * @param v         values
     * @param login     login to create, or {@code null}
     * @return the staff record and the temporary password
     */
    // req: API-STF-03, FR-ADM-004
    @Transactional
    public Created create(long schoolId, String position, LocalDate startDate, StaffValues v, LoginValues login) {
        guard.requireSchool(STAFF_MANAGE, schoolId);
        requireActiveSchool(schoolId);
        requirePosition(position);
        String code = blankToNull(v.staffCode());
        requireUniqueCode(code, null);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into staff (registered_school_id, staff_code, name_kh, name_latin, gender, date_of_birth,
                                           phone, qualification)
                        values (?, ?, ?, ?, ?, ?, ?, ?)""")
                .param(schoolId).param(code).param(v.nameKh()).param(blankToNull(v.nameLatin()))
                .param(blankToNull(v.gender())).param(v.dateOfBirth()).param(blankToNull(v.phone()))
                .param(blankToNull(v.qualification()))
                .update(keys, "id");
        long staffId = keys.getKeyAs(Number.class).longValue();
        audit.record(AuditEntry.of("INSERT", "staff", staffId, schoolId, null, snapshot(detail(staffId))));
        insertAssignment(schoolId, staffId, position, startDate);
        String temporary = null;
        if (login != null) {
            WithPassword created = users.create(login.username(), v.nameKh(), blankToNull(v.phone()), null, "km",
                    new RoleSpec(login.roleCode(), schoolId, null, null));
            jdbc.sql("update staff set user_id = ? where id = ?").param(Long.valueOf(created.user().id()))
                    .param(staffId).update();
            temporary = created.temporaryPassword();
        }
        return new Created(detail(staffId), temporary);
    }

    /**
     * 교직원 수정 (버전 확인; 등록 학교 또는 현재 배치 학교의 STAFF_MANAGE).
     * Updates a staff record with optimistic locking; needs STAFF_MANAGE for the registering school or a school
     * where the person currently works.
     *
     * @param staffId staff
     * @param version version the client saw
     * @param v       new values ({@code null} = keep)
     * @return details
     */
    // req: API-STF-04
    @Transactional
    public StaffDetail update(long staffId, int version, StaffValues v) {
        AccessScope scope = guard.scopeFor(STAFF_MANAGE);
        StaffDetail before = detail(staffId);
        requireManageable(scope, before);
        String code = v.staffCode() != null ? blankToNull(v.staffCode()) : before.staffCode();
        requireUniqueCode(code, staffId);
        int rows = jdbc.sql("""
                        update staff set staff_code = ?, name_kh = ?, name_latin = ?, gender = ?, date_of_birth = ?,
                               phone = ?, qualification = ?, version = version + 1, updated_at = current_timestamp
                        where id = ? and version = ?""")
                .param(code)
                .param(v.nameKh() != null ? v.nameKh() : before.nameKh())
                .param(v.nameLatin() != null ? blankToNull(v.nameLatin()) : before.nameLatin())
                .param(v.gender() != null ? blankToNull(v.gender()) : before.gender())
                .param(v.dateOfBirth() != null ? v.dateOfBirth()
                        : before.dateOfBirth() == null ? null : LocalDate.parse(before.dateOfBirth()))
                .param(v.phone() != null ? blankToNull(v.phone()) : before.phone())
                .param(v.qualification() != null ? blankToNull(v.qualification()) : before.qualification())
                .param(staffId).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        StaffDetail after = detail(staffId);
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
        if (!newData.isEmpty()) {
            audit.record(AuditEntry.of("UPDATE", "staff", staffId, Long.valueOf(after.registeredSchoolId()),
                    oldData, newData));
            if (newData.containsKey("nameKh")) {
                after.assignments().stream().filter(x -> x.endDate() == null)
                        .forEach(x -> evictClassList(Long.parseLong(x.schoolId())));
            }
        }
        return after;
    }

    /**
     * 학교에 배치 (전입). 교직원은 ID(내 범위) 또는 교원 번호(다른 학교에서 전입)로 지정.
     * Assigns a staff member to the school. The person is given by ID (must be in the caller's scope) or by
     * staff code — the code lookup crosses schools so a school can receive a teacher transferred from
     * elsewhere; it reveals only the internal ID.
     *
     * @param schoolId  school
     * @param staffId   staff ID or {@code null}
     * @param staffCode staff code or {@code null}
     * @param position  position
     * @param startDate first day
     * @return the staff details
     */
    // req: API-STF-05, FR-ADM-004
    @Transactional
    public StaffDetail assign(long schoolId, Long staffId, String staffCode, String position, LocalDate startDate) {
        AccessScope scope = guard.scopeFor(STAFF_MANAGE);
        guard.requireSchoolInScope(scope, schoolId);
        requireActiveSchool(schoolId);
        requirePosition(position);
        long id;
        if (staffId != null) {
            id = staffId;
            requireVisible(scope, detail(id));
        } else if (staffCode != null && !staffCode.isBlank()) {
            id = system.read(() -> jdbc.sql("select id from staff where staff_code = ?").param(staffCode.trim())
                    .query(Long.class).optional()).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        } else {
            throw fieldError("staffId", FieldErrorCode.REQUIRED);
        }
        insertAssignment(schoolId, id, position, startDate);
        return detail(id);
    }

    /**
     * 배치 종료 (전출·퇴직). 그 학교의 로그인 역할도 제거.
     * Ends an assignment (transfer or retirement); the row is kept as history. The person's login roles at that
     * school are removed in the same transaction and their tokens are refreshed (permission version).
     *
     * @param assignmentId assignment
     * @param endDate      last day
     * @return the staff details
     */
    // req: API-STF-06, FR-ADM-004, NFR-SEC-ACCESS
    @Transactional
    public StaffDetail endAssignment(long assignmentId, LocalDate endDate) {
        AccessScope scope = guard.scopeFor(STAFF_MANAGE);
        record Row(long schoolId, long staffId, LocalDate start, LocalDate end) {
        }
        Row row = jdbc.sql("select school_id, staff_id, start_date, end_date from school_staff where id = ?")
                .param(assignmentId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getDate(3).toLocalDate(),
                        rs.getDate(4) == null ? null : rs.getDate(4).toLocalDate()))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        guard.requireSchoolInScope(scope, row.schoolId());
        if (row.end() != null) {
            throw fieldError("endDate", FieldErrorCode.INVALID_VALUE);
        }
        if (endDate.isBefore(row.start())) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
        }
        jdbc.sql("update school_staff set end_date = ? where id = ?").param(endDate).param(assignmentId).update();
        audit.record(AuditEntry.of("UPDATE", "school_staff", assignmentId, row.schoolId(),
                Map.of("endDate", "-"), Map.of("endDate", endDate.toString())));
        removeSchoolRoles(row.staffId(), row.schoolId());
        evictClassList(row.schoolId());
        return detail(row.staffId());
    }

    // ------------------------------------------------------------------------------------------------

    /** The school's class list (current year) shows homeroom names: clear it after commit. */
    private void evictClassList(long schoolId) {
        jdbc.sql("select id from academic_years where is_current").query(Long.class).optional()
                .ifPresent(year -> classes.evictAfterCommit(schoolId, year));
    }

    private void insertAssignment(long schoolId, long staffId, String position, LocalDate startDate) {
        int open = jdbc.sql("select count(*) from school_staff where staff_id = ? and school_id = ? and end_date is null")
                .param(staffId).param(schoolId).query(Integer.class).single();
        if (open > 0) {
            throw new ApiException(ErrorCode.STAFF_ALREADY_ASSIGNED);
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("insert into school_staff (school_id, staff_id, position, start_date) values (?, ?, ?, ?)")
                .param(schoolId).param(staffId).param(position).param(startDate)
                .update(keys, "id");
        audit.record(AuditEntry.of("INSERT", "school_staff", keys.getKeyAs(Number.class).longValue(), schoolId,
                null, Map.of("staffId", staffId, "position", position, "startDate", startDate.toString())));
    }

    private void removeSchoolRoles(long staffId, long schoolId) {
        Long userId = jdbc.sql("select user_id from staff where id = ?").param(staffId).query(Long.class)
                .optional().orElse(null);
        if (userId == null) {
            return;
        }
        int still = jdbc.sql("select count(*) from school_staff where staff_id = ? and school_id = ? and end_date is null")
                .param(staffId).param(schoolId).query(Integer.class).single();
        if (still > 0) {
            return;
        }
        List<Long> roleIds = jdbc.sql("select id from user_roles where user_id = ? and school_id = ?")
                .param(userId).param(schoolId).query(Long.class).list();
        if (roleIds.isEmpty()) {
            return;
        }
        jdbc.sql("delete from user_roles where user_id = ? and school_id = ?").param(userId).param(schoolId).update();
        versions.bump(Set.of(userId));
        for (Long roleId : roleIds) {
            audit.record(AuditEntry.of("DELETE", "user_roles", roleId, schoolId,
                    Map.of("userId", userId, "reason", "assignment ended"), null));
        }
    }

    private StaffDetail detail(long staffId) {
        List<Assignment> history = jdbc.sql("""
                        select ss.id, ss.school_id, sc.name_kh, ss.position, ss.start_date, ss.end_date
                        from school_staff ss join schools sc on sc.id = ss.school_id
                        where ss.staff_id = ? order by ss.start_date desc, ss.id desc""")
                .param(staffId)
                .query((rs, n) -> new Assignment(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getDate(5).toLocalDate().toString(),
                        rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate().toString()))
                .list();
        return jdbc.sql("""
                        select id, staff_code, name_kh, name_latin, gender, date_of_birth, phone, qualification,
                               registered_school_id, user_id, version
                        from staff where id = ?""")
                .param(staffId)
                .query((rs, n) -> new StaffDetail(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate().toString(),
                        rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getInt(11), history))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** Visible: registering school or any assignment's school inside the scope (as RLS, V66). */
    private void requireVisible(AccessScope scope, StaffDetail staff) {
        if (scope.all()) {
            return;
        }
        List<Long> schools = new ArrayList<>();
        schools.add(Long.valueOf(staff.registeredSchoolId()));
        staff.assignments().forEach(a -> schools.add(Long.valueOf(a.schoolId())));
        if (!anyCovered(scope, schools)) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    /** Manageable: registering school or a school where the person works now. */
    private void requireManageable(AccessScope scope, StaffDetail staff) {
        if (scope.all()) {
            return;
        }
        List<Long> schools = new ArrayList<>();
        schools.add(Long.valueOf(staff.registeredSchoolId()));
        staff.assignments().stream().filter(a -> a.endDate() == null)
                .forEach(a -> schools.add(Long.valueOf(a.schoolId())));
        if (!anyCovered(scope, schools)) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    private boolean anyCovered(AccessScope scope, List<Long> schoolIds) {
        for (Long schoolId : schoolIds) {
            Optional<long[]> location = jdbc.sql("""
                            select s.district_id, d.province_id from schools s join districts d on d.id = s.district_id
                            where s.id = ?""")
                    .param(schoolId).query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).optional();
            if (location.isPresent() && scope.covers(schoolId, location.get()[0], location.get()[1])) {
                return true;
            }
        }
        return false;
    }

    private void requireActiveSchool(long schoolId) {
        Boolean active = jdbc.sql("select is_active from schools where id = ?").param(schoolId).query(Boolean.class)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!active) {
            throw new ApiException(ErrorCode.SCHOOL_INACTIVE);
        }
    }

    private static void requirePosition(String position) {
        if (position == null || !POSITIONS.contains(position)) {
            throw fieldError("position", FieldErrorCode.INVALID_VALUE);
        }
    }

    private void requireUniqueCode(String code, Long exceptStaffId) {
        if (code == null) {
            return;
        }
        // Codes are unique nationwide; check across schools (RLS would hide other schools' rows).
        int n = system.read(() -> jdbc.sql("select count(*) from staff where staff_code = ? and id <> ?")
                .param(code).param(exceptStaffId == null ? -1L : exceptStaffId).query(Integer.class).single());
        if (n > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "staffCode", "value", code));
        }
    }

    private static Map<String, Object> snapshot(StaffDetail s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("staffCode", s.staffCode());
        m.put("nameKh", s.nameKh());
        m.put("nameLatin", s.nameLatin());
        m.put("gender", s.gender());
        m.put("dateOfBirth", s.dateOfBirth());
        m.put("phone", s.phone() == null ? null : kh.sms.shared.logging.PiiMask.maskPhone(s.phone()));
        m.put("qualification", s.qualification());
        return m;
    }

    private static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
