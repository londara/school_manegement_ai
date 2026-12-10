package kh.sms.communication.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.jobs.JobQueue;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.security.RoleGrant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공지: 작성·수정·삭제 (범위 확인), 나에게 온 공지, 관리 목록.
 * Announcements (FR-COM-001, BR-063): a target (one class, one school, one district, one province or the whole
 * country) and an audience (everyone, staff, parents or students of that target).
 *
 * <p>Who may write: {@code ANNOUNCEMENT_MANAGE} inside the target — school staff for their school or one of its
 * classes, a district officer for the district or its schools, a province officer for the province, its districts
 * and schools, nationwide roles for everything. A school or class outside the caller's scope answers
 * {@code NOT_FOUND} (no hint that it exists, as everywhere else); a district, province or the whole country outside
 * it answers {@code FORBIDDEN}. "Also on Telegram" queues a fan-out job (lowest priority); saving never waits for
 * Telegram. Every change is audited.
 */
// req: FR-COM-001, FR-COM-002, BR-063, API-COM-01..03, TC-009-01
@Service
public class AnnouncementService {

    /** Permission to write announcements. */
    public static final String MANAGE = "ANNOUNCEMENT_MANAGE";
    static final Set<String> AUDIENCES = Set.of("ALL", "STAFF", "PARENTS", "STUDENTS");
    static final int MAX_PAGE = 50;

    /**
     * 새 공지 / 수정 값.
     * Values of a new announcement.
     *
     * @param schoolId     school target (or the class's school)
     * @param classId      class target (inside the school)
     * @param districtId   district target
     * @param provinceId   province target
     * @param audience     ALL, STAFF, PARENTS or STUDENTS
     * @param title        title
     * @param body         text
     * @param sendTelegram also send on Telegram
     */
    public record NewAnnouncement(Long schoolId, Long classId, Long districtId, Long provinceId, String audience,
            String title, String body, boolean sendTelegram) {
    }

    /**
     * 공지 1건.
     * One announcement.
     *
     * @param id           ID
     * @param schoolId     school target or {@code null}
     * @param classId      class target or {@code null}
     * @param className    class name or {@code null}
     * @param districtId   district target or {@code null}
     * @param provinceId   province target or {@code null}
     * @param audience     audience
     * @param title        title
     * @param body         text
     * @param sendTelegram sent on Telegram too
     * @param createdBy    author's name
     * @param createdAt    created
     * @param updatedAt    last edited or {@code null}
     * @param version      version (for editing)
     */
    public record Announcement(String id, String schoolId, String classId, String className, String districtId,
            String provinceId, String audience, String title, String body, boolean sendTelegram, String createdBy,
            String createdAt, String updatedAt, int version) {
    }

    private record Row(long id, Long schoolId, Long classId, Long districtId, Long provinceId, String audience,
            String title, String body, long createdBy, int version) {
    }

    /** Where a reader belongs, for one audience. */
    private record Places(String audience, Set<Long> schools, Set<Long> classes, Set<Long> districts,
            Set<Long> provinces) {
    }

    private static final String COLUMNS = """
            a.id, a.school_id, a.class_id, c.name, a.district_id, a.province_id, a.audience, a.title, a.body,
            a.send_telegram, u.display_name, a.created_at, a.updated_at, a.version
            from announcements a join users u on u.id = a.created_by left join classes c on c.id = a.class_id""";

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final JobQueue jobs;
    private final Clock clock;
    private final NotificationRepository outbox;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc  JDBC client
     * @param guard access guard
     * @param audit audit log
     * @param jobs  job queue (Telegram fan-out)
     * @param clock clock
     * @param outbox  Telegram outbox (a removed announcement's waiting messages are cancelled)
     */
    public AnnouncementService(JdbcClient jdbc, AccessGuard guard, AuditService audit, JobQueue jobs, Clock clock,
            NotificationRepository outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.guard = guard;
        this.audit = audit;
        this.jobs = jobs;
        this.clock = clock;
    }

    // ---------------------------------------------------------------------------------------------
    // Write (API-COM-02 / 03)
    // ---------------------------------------------------------------------------------------------

    /**
     * 공지 작성.
     * Creates an announcement inside the caller's scope; "also on Telegram" queues the fan-out job.
     *
     * @param a values
     * @return the announcement
     */
    // req: API-COM-02, FR-COM-001, BR-063
    @Transactional
    public Announcement create(NewAnnouncement a) {
        CurrentUser user = guard.require(MANAGE);
        requireAudience(a.audience());
        Long schoolId = a.schoolId();
        if (a.classId() != null) {
            Long classSchool = jdbc.sql("select school_id from classes where id = ?").param(a.classId())
                    .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            if (schoolId != null && !schoolId.equals(classSchool)) {
                throw invalid("classId");
            }
            schoolId = classSchool;
        }
        int targets = (schoolId == null ? 0 : 1) + (a.districtId() == null ? 0 : 1) + (a.provinceId() == null ? 0 : 1);
        if (targets > 1) {
            throw invalid("schoolId");
        }
        requireManage(schoolId, a.districtId(), a.provinceId());

        Timestamp now = DbTime.timestamp(clock);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into announcements (school_id, class_id, district_id, province_id, audience, title, body,
                                                   send_telegram, created_by, created_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(schoolId, a.classId(), a.districtId(), a.provinceId(), a.audience(), a.title().strip(),
                        a.body().strip(), a.sendTelegram(), user.userId(), now)
                .update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("schoolId", schoolId);
        after.put("classId", a.classId());
        after.put("districtId", a.districtId());
        after.put("provinceId", a.provinceId());
        after.put("audience", a.audience());
        after.put("title", a.title().strip());
        after.put("sendTelegram", a.sendTelegram());
        audit.record(AuditEntry.of("INSERT", "announcements", id, schoolId, null, after));
        if (a.sendTelegram()) {
            // README §7 item 13: the job writes the messages; the sender sends them at the lowest priority
            jobs.enqueue(AnnouncementFanoutJob.TYPE, schoolId, new AnnouncementFanoutJob.Payload(id));
        }
        return get(id);
    }

    /**
     * 공지 수정 (제목·본문·대상층). 텔레그램은 다시 보내지 않는다.
     * Edits the title, text or audience (the target stays). Telegram is not sent again.
     *
     * @param id       announcement
     * @param version  version read
     * @param audience new audience or {@code null}
     * @param title    new title or {@code null}
     * @param body     new text or {@code null}
     * @return the announcement
     */
    // req: API-COM-03
    @Transactional
    public Announcement update(long id, int version, String audience, String title, String body) {
        CurrentUser user = guard.require(MANAGE);
        Row row = row(id);
        requireEditor(row);
        if (audience != null) {
            requireAudience(audience);
        }
        String newAudience = audience == null ? row.audience() : audience;
        String newTitle = title == null ? row.title() : title.strip();
        String newBody = body == null ? row.body() : body.strip();
        // conditional write: a parallel edit with the same version loses (RA-5-04)
        int rows = jdbc.sql("""
                        update announcements set audience = ?, title = ?, body = ?, updated_by = ?, updated_at = ?,
                               version = version + 1
                        where id = ? and version = ? and removed_at is null""")
                .params(newAudience, newTitle, newBody, user.userId(), DbTime.timestamp(clock), id, version).update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        audit.record(AuditEntry.of("UPDATE", "announcements", id, row.schoolId(),
                Map.of("audience", row.audience(), "title", row.title(), "body", row.body()),
                Map.of("audience", newAudience, "title", newTitle, "body", newBody)));
        return get(id);
    }

    /**
     * 공지 삭제 (보관, 화면에서 사라짐). 아직 안 보낸 텔레그램 메시지도 취소.
     * Removes an announcement (kept for the audit); Telegram messages not sent yet are cancelled.
     *
     * @param id announcement
     */
    // req: API-COM-03
    @Transactional
    public void remove(long id) {
        CurrentUser user = guard.require(MANAGE);
        Row row = row(id);
        requireEditor(row);
        int rows = jdbc.sql("update announcements set removed_by = ?, removed_at = ? where id = ? and removed_at is null")
                .params(user.userId(), DbTime.timestamp(clock), id).update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        audit.record(AuditEntry.of("DELETE", "announcements", id, row.schoolId(),
                Map.of("title", row.title(), "audience", row.audience()), null));
        // its Telegram messages still waiting are not sent (code review M2: a national post takes hours)
        outbox.cancelRelatedAfterCommit("announcements", List.of(id), "announcement removed");
    }

    // ---------------------------------------------------------------------------------------------
    // Read (API-COM-01)
    // ---------------------------------------------------------------------------------------------

    /**
     * 나에게 온 공지 (최신순, 키셋 페이지).
     * Announcements for me, newest first: those of my schools (and my children's classes), my district, my province
     * and the whole country, for my audiences (staff, parent, student).
     *
     * @param before only older than this ID, or {@code null}
     * @param limit  page size (at most 50)
     * @return announcements
     */
    // req: API-COM-01, FR-COM-002, TC-009-01
    @Transactional(readOnly = true)
    public List<Announcement> forMe(Long before, int limit) {
        CurrentUser user = CurrentUsers.require();
        return query(places(user), before, null, Math.max(1, Math.min(limit, MAX_PAGE)));
    }

    /**
     * 읽지 않은 공지 수 (최대 99).
     * How many announcements for me are newer than my last look (at most 99, for the bell).
     *
     * @return the count
     */
    // req: FR-COM-002
    @Transactional(readOnly = true)
    public int unreadForMe() {
        CurrentUser user = CurrentUsers.require();
        Timestamp seen = jdbc.sql("select announcements_read_at from users where id = ?").param(user.userId())
                .query(Timestamp.class).optional().orElse(null);
        return query(places(user), null, seen, 99).size();
    }

    /**
     * 학생 한 명의 가족에게 보이는 최근 공지 (부모 요약 화면).
     * The latest announcements a child's family sees (the parent summary, API-PAR-02): the child's school and
     * class, its district, province and the country; audience everyone plus the reader's own audience — a parent
     * sees parents' announcements, the student sees students' ones, never each other's (review minor 8).
     *
     * @param schoolId the child's school
     * @param classId  the child's class
     * @param audience {@code PARENTS} or {@code STUDENTS}: who is reading
     * @param limit    how many
     * @return announcements
     */
    // req: API-PAR-02, FR-PAR-001, S7-T03 (review minor 8)
    @Transactional(readOnly = true)
    public List<Announcement> forChild(long schoolId, long classId, String audience, int limit) {
        if (!"PARENTS".equals(audience) && !"STUDENTS".equals(audience)) {
            throw invalid("audience");
        }
        return query(List.of(withArea(audience, Set.of(schoolId), Set.of(classId), Set.of(), Set.of())), null, null,
                limit);
    }

    /**
     * 내가 관리할 수 있는 공지 (작성 화면 목록).
     * Announcements the caller may manage (their scope), newest first.
     *
     * @param before only older than this ID, or {@code null}
     * @param limit  page size (at most 50)
     * @return announcements
     */
    // req: API-COM-01 (staff list), API-COM-03
    @Transactional(readOnly = true)
    public List<Announcement> managed(Long before, int limit) {
        AccessScope scope = guard.scopeFor(MANAGE);
        StringBuilder where = new StringBuilder("a.removed_at is null");
        Map<String, Object> params = new LinkedHashMap<>();
        if (!scope.all()) {
            where.append(" ").append("""
                     and (a.school_id in (select s.id from schools s where s.id in (:schools)
                                            or s.district_id in (:districts)
                                            or s.district_id in (select d.id from districts d where d.province_id in (:provinces)))
                          or a.district_id in (:districts)
                          or a.district_id in (select d.id from districts d where d.province_id in (:provinces))
                          or a.province_id in (:provinces))""");
            params.put("schools", orNone(scope.schoolIds()));
            params.put("districts", orNone(scope.districtIds()));
            params.put("provinces", orNone(scope.provinceIds()));
        }
        if (before != null) {
            where.append(" and a.id < :before");
            params.put("before", before);
        }
        params.put("limit", Math.max(1, Math.min(limit, MAX_PAGE)));
        return jdbc.sql("select " + COLUMNS + " where " + where + " order by a.id desc limit :limit")
                .params(params).query((rs, n) -> map(rs)).list();
    }

    /**
     * 공지 1건 (읽을 수 있을 때).
     * One announcement.
     *
     * @param id ID
     * @return the announcement
     */
    // req: API-COM-01
    @Transactional(readOnly = true)
    public Announcement get(long id) {
        return jdbc.sql("select " + COLUMNS + " where a.id = ? and a.removed_at is null").param(id)
                .query((rs, n) -> map(rs)).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private List<Announcement> query(List<Places> places, Long before, Timestamp after, int limit) {
        if (places.isEmpty()) {
            return List.of();
        }
        StringBuilder where = new StringBuilder("a.removed_at is null and (");
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < places.size(); i++) {
            Places p = places.get(i);
            where.append(i == 0 ? "" : " or ").append("""
                    (a.audience in ('ALL', :aud%1$d)
                     and ((a.school_id in (:sch%1$d) and (a.class_id is null or %2$s))
                          or a.district_id in (:dis%1$d) or a.province_id in (:pro%1$d)
                          or (a.school_id is null and a.district_id is null and a.province_id is null)))"""
                    .formatted(i, p.classes() == null ? "1 = 1" : "a.class_id in (:cls" + i + ")"));
            params.put("aud" + i, p.audience());
            params.put("sch" + i, orNone(p.schools()));
            params.put("dis" + i, orNone(p.districts()));
            params.put("pro" + i, orNone(p.provinces()));
            if (p.classes() != null) {
                params.put("cls" + i, orNone(p.classes()));
            }
        }
        where.append(")");
        if (before != null) {
            where.append(" and a.id < :before");
            params.put("before", before);
        }
        if (after != null) {
            where.append(" and a.created_at > :after");
            params.put("after", after);
        }
        params.put("limit", limit);
        return jdbc.sql("select " + COLUMNS + " where " + where + " order by a.id desc limit :limit")
                .params(params).query((rs, n) -> map(rs)).list();
    }

    /** The reader's places for each of their audiences. Staff see every class of their schools. */
    private List<Places> places(CurrentUser user) {
        List<Places> out = new ArrayList<>();
        Set<Long> schools = new HashSet<>();
        Set<Long> districts = new HashSet<>();
        Set<Long> provinces = new HashSet<>();
        boolean staff = false;
        for (RoleGrant g : user.roles()) {
            switch (g.scopeType()) {
                case "SCHOOL" -> {
                    staff = true;
                    schools.add(g.scopeId());
                }
                case "DISTRICT" -> {
                    staff = true;
                    districts.add(g.scopeId());
                }
                case "PROVINCE" -> {
                    staff = true;
                    provinces.add(g.scopeId());
                }
                case "NATIONAL", "SYSTEM" -> staff = true;
                default -> {
                    // SELF: parent or student, below
                }
            }
        }
        if (staff) {
            out.add(withArea("STAFF", schools, null, districts, provinces));
        }
        if (user.hasRole("PARENT")) {
            addEnrolled(out, "PARENTS", """
                    select e.school_id, e.class_id from guardians g
                    join student_guardians sg on sg.guardian_id = g.id
                    join enrollments e on e.student_id = sg.student_id and e.status = 'ACTIVE'
                    where g.user_id = ?""", user.userId());
        }
        if (user.hasRole("STUDENT")) {
            addEnrolled(out, "STUDENTS", """
                    select e.school_id, e.class_id from students s
                    join enrollments e on e.student_id = s.id and e.status = 'ACTIVE'
                    where s.user_id = ?""", user.userId());
        }
        return out;
    }

    private void addEnrolled(List<Places> out, String audience, String sql, long userId) {
        Set<Long> schools = new HashSet<>();
        Set<Long> classes = new HashSet<>();
        jdbc.sql(sql).param(userId).query((rs, n) -> {
            schools.add(rs.getLong(1));
            classes.add(rs.getLong(2));
            return null;
        }).list();
        out.add(withArea(audience, schools, classes, Set.of(), Set.of()));
    }

    /** Adds the districts and provinces of the schools (and the provinces of the districts). */
    private Places withArea(String audience, Set<Long> schools, Set<Long> classes, Set<Long> districts,
            Set<Long> provinces) {
        Set<Long> d = new HashSet<>(districts);
        Set<Long> p = new HashSet<>(provinces);
        if (!schools.isEmpty()) {
            jdbc.sql("select s.district_id, x.province_id from schools s join districts x on x.id = s.district_id "
                    + "where s.id in (:ids)").param("ids", schools).query((rs, n) -> {
                        d.add(rs.getLong(1));
                        p.add(rs.getLong(2));
                        return null;
                    }).list();
        }
        if (!districts.isEmpty()) {
            jdbc.sql("select province_id from districts where id in (:ids)").param("ids", districts)
                    .query(Long.class).list().forEach(p::add);
        }
        return new Places(audience, schools, classes, d, p);
    }

    /** Write rights for a target: 404 for a school outside the scope, 403 for an area outside it. */
    private void requireManage(Long schoolId, Long districtId, Long provinceId) {
        AccessScope scope = guard.scopeFor(MANAGE);
        if (schoolId != null) {
            guard.requireSchoolInScope(scope, schoolId);
            return;
        }
        if (scope.all()) {
            return;
        }
        if (districtId != null) {
            Long province = jdbc.sql("select province_id from districts where id = ?").param(districtId)
                    .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            if (scope.districtIds().contains(districtId) || scope.provinceIds().contains(province)) {
                return;
            }
        } else if (provinceId != null && scope.provinceIds().contains(provinceId)) {
            return;
        }
        throw new ApiException(ErrorCode.FORBIDDEN);
    }

    /**
     * Edit / remove rights: the permission inside the announcement's target, checked again every time — also for
     * the author, who loses the right with the scope (moved to another school, district role removed; review
     * minor 6).
     */
    // req: S7-T03 (review minor 6), BR-063
    private void requireEditor(Row row) {
        requireManage(row.schoolId(), row.districtId(), row.provinceId());
    }

    private Row row(long id) {
        Row row = jdbc.sql("""
                        select id, school_id, class_id, cast(district_id as bigint), cast(province_id as bigint),
                               audience, title, body, created_by, version
                        from announcements where id = ? and removed_at is null""")
                .param(id)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getObject(2, Long.class), rs.getObject(3, Long.class),
                        rs.getObject(4, Long.class), rs.getObject(5, Long.class), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getLong(9), rs.getInt(10)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        // a school's announcement outside my scope does not exist for me (404)
        if (row.schoolId() != null) {
            guard.requireSchoolInScope(guard.scopeFor(MANAGE), row.schoolId());
        }
        return row;
    }

    private static void requireAudience(String audience) {
        if (audience == null || !AUDIENCES.contains(audience)) {
            throw invalid("audience");
        }
    }

    private static ApiException invalid(String field) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                List.of(FieldViolation.of(field, FieldErrorCode.INVALID_VALUE)), Map.of());
    }

    /** An empty IN list is not valid SQL: use an ID that never exists. */
    private static Set<Long> orNone(Set<Long> ids) {
        return ids == null || ids.isEmpty() ? Set.of(-1L) : ids;
    }

    private static Announcement map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Announcement(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getBoolean(10),
                rs.getString(11), instant(rs.getTimestamp(12)), instant(rs.getTimestamp(13)), rs.getInt(14));
    }

    private static String instant(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }
}
