package kh.sms.org.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.db.Like;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 학교 관리: 조회는 범위 안, 생성·수정은 슈퍼 관리자(SCHOOL_MANAGE)만.
 * Schools: anyone may read the schools inside their scope; only the super admin (SCHOOL_MANAGE) creates and
 * edits them (AMB-010). Row-level security in PostgreSQL enforces the same (V6).
 */
// req: FR-ADM-001, API-SCH-01..05, BR-050, AMB-010, UC-002
@Service
public class SchoolService {

    static final String SCHOOL_MANAGE = "SCHOOL_MANAGE";
    private static final Set<String> LIST_PERMISSIONS = Set.of(SCHOOL_MANAGE, "REPORT_VIEW_SCHOOL",
            "REPORT_VIEW_DISTRICT", "REPORT_VIEW_PROVINCE", "REPORT_VIEW_NATIONAL");

    /**
     * 목록 필터.
     * List filter.
     *
     * @param provinceId province
     * @param districtId district
     * @param levelId    level taught
     * @param q          part of the name or the EMIS code
     * @param active     active flag
     */
    public record Filter(Long provinceId, Long districtId, Long levelId, String q, Boolean active) {
    }

    /**
     * 목록 행.
     * List row.
     *
     * @param id         school ID
     * @param emisCode   EMIS code
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param districtId district
     * @param provinceId province
     * @param active     active
     */
    public record SchoolRow(String id, String emisCode, String nameKh, String nameEn, String districtId,
            String provinceId, boolean active) {
    }

    /**
     * 학교 상세.
     * School details.
     *
     * @param id         school ID
     * @param emisCode   EMIS code (optional)
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param districtId district
     * @param provinceId province
     * @param communeId  commune
     * @param village    village
     * @param phone      phone
     * @param email      email
     * @param active     active
     * @param levelIds   levels taught
     * @param version    version for optimistic locking
     */
    public record SchoolDetail(String id, String emisCode, String nameKh, String nameEn, String districtId,
            String provinceId, String communeId, String village, String phone, String email, boolean active,
            List<String> levelIds, int version) {
    }

    /**
     * 생성·수정 값 (수정 시 null = 그대로).
     * Values for create / update ({@code null} keeps the current value on update).
     *
     * @param emisCode   EMIS code
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param districtId district
     * @param communeId  commune
     * @param village    village
     * @param phone      phone
     * @param email      email
     * @param active     active
     * @param levelIds   levels taught (create only)
     */
    public record SchoolValues(String emisCode, String nameKh, String nameEn, Long districtId, Long communeId,
            String village, String phone, String email, Boolean active, Set<Integer> levelIds) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc  JDBC client
     * @param guard access guard
     * @param audit audit log
     */
    public SchoolService(JdbcClient jdbc, AccessGuard guard, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
    }

    /**
     * 범위 안 학교 목록 (담당자·슈퍼 관리자).
     * Schools inside the caller's scope (officers, directors, super admin), keyset-paged.
     *
     * @param filter filter
     * @param cursor cursor
     * @param limit  page size
     * @return the page
     */
    // req: API-SCH-01, API §5
    @Transactional(readOnly = true)
    public PageResponse<SchoolRow> list(Filter filter, String cursor, Integer limit) {
        if (CurrentUsers.require().permissions().stream().noneMatch(LIST_PERMISSIONS::contains)) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        AccessScope scope = guard.scopeOfAnyRole();
        int size = Cursor.limit(limit);
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("""
                select s.id, s.emis_code, s.name_kh, s.name_en, s.district_id, d.province_id, s.is_active
                from schools s join districts d on d.id = s.district_id where s.id > ?""");
        params.add(Cursor.decode(cursor));
        if (!scope.all()) {
            sql.append(" and (").append(in("s.id", scope.schoolIds(), params)).append(" or ")
                    .append(in("s.district_id", scope.districtIds(), params)).append(" or ")
                    .append(in("d.province_id", scope.provinceIds(), params)).append(')');
        }
        if (filter.provinceId() != null) {
            sql.append(" and d.province_id = ?");
            params.add(filter.provinceId());
        }
        if (filter.districtId() != null) {
            sql.append(" and s.district_id = ?");
            params.add(filter.districtId());
        }
        if (filter.levelId() != null) {
            sql.append(" and exists (select 1 from school_levels sl where sl.school_id = s.id and sl.level_id = ?)");
            params.add(filter.levelId());
        }
        if (filter.q() != null && filter.q().length() >= 2) {
            sql.append(" and (s.name_kh like ? or lower(coalesce(s.name_en, '')) like ? or s.emis_code = ?)");
            params.add(Like.contains(filter.q()));
            params.add(Like.containsLower(filter.q()));
            params.add(filter.q());
        }
        if (filter.active() != null) {
            sql.append(" and s.is_active = ?");
            params.add(filter.active());
        }
        sql.append(" order by s.id limit ?");
        params.add(size + 1);
        List<SchoolRow> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new SchoolRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBoolean(7)))
                .list();
        return Cursor.page(rows, size, r -> Long.parseLong(r.id()));
    }

    /**
     * 학교 상세 (범위 밖이면 NOT_FOUND).
     * School details; NOT_FOUND outside the caller's scope.
     *
     * @param schoolId school ID
     * @return the details
     */
    // req: API-SCH-02, NFR-SEC-ACCESS
    @Transactional(readOnly = true)
    public SchoolDetail get(long schoolId) {
        guard.requireSchoolInScope(guard.scopeOfAnyRole(), schoolId);
        return detail(schoolId);
    }

    /**
     * 학교 생성 (슈퍼 관리자).
     * Creates a school (super admin).
     *
     * @param v values
     * @return the new school
     */
    // req: FR-ADM-001, API-SCH-03
    @Transactional
    public SchoolDetail create(SchoolValues v) {
        guard.require(SCHOOL_MANAGE);
        validateLocation(v.districtId(), v.communeId());
        validateLevels(v.levelIds());
        requireUniqueEmis(v.emisCode(), null);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into schools (emis_code, name_kh, name_en, district_id, commune_id, village, phone, email,
                                             is_active)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .param(blankToNull(v.emisCode())).param(v.nameKh()).param(blankToNull(v.nameEn()))
                .param(v.districtId()).param(v.communeId()).param(blankToNull(v.village()))
                .param(blankToNull(v.phone())).param(blankToNull(v.email()))
                .param(v.active() == null || v.active())
                .update(keys, "id");
        long id = keys.getKeyAs(Long.class);
        saveLevels(id, v.levelIds());
        SchoolDetail created = detail(id);
        audit.record(AuditEntry.of("INSERT", "schools", id, id, null, snapshot(created)));
        return created;
    }

    /**
     * 학교 수정 (버전 확인).
     * Updates a school with optimistic locking.
     *
     * @param schoolId school ID
     * @param version  version the client saw
     * @param v        new values ({@code null} = keep)
     * @return the updated school
     */
    // req: FR-ADM-001, API-SCH-04, API §8
    @Transactional
    public SchoolDetail update(long schoolId, int version, SchoolValues v) {
        guard.require(SCHOOL_MANAGE);
        SchoolDetail before = detail(schoolId);
        if (before.version() != version) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        Long districtId = v.districtId() != null ? v.districtId() : Long.valueOf(before.districtId());
        Long communeId = v.communeId() != null ? v.communeId()
                : (v.districtId() != null ? null : parse(before.communeId()));
        validateLocation(districtId, communeId);
        String emis = v.emisCode() != null ? blankToNull(v.emisCode()) : before.emisCode();
        requireUniqueEmis(emis, schoolId);
        int rows = jdbc.sql("""
                        update schools set emis_code = ?, name_kh = ?, name_en = ?, district_id = ?, commune_id = ?,
                               village = ?, phone = ?, email = ?, is_active = ?, version = version + 1,
                               updated_at = current_timestamp
                        where id = ? and version = ?""")
                .param(emis)
                .param(v.nameKh() != null ? v.nameKh() : before.nameKh())
                .param(v.nameEn() != null ? blankToNull(v.nameEn()) : before.nameEn())
                .param(districtId).param(communeId)
                .param(v.village() != null ? blankToNull(v.village()) : before.village())
                .param(v.phone() != null ? blankToNull(v.phone()) : before.phone())
                .param(v.email() != null ? blankToNull(v.email()) : before.email())
                .param(v.active() != null ? v.active() : before.active())
                .param(schoolId).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        SchoolDetail after = detail(schoolId);
        Map<String, Object> oldData = new LinkedHashMap<>();
        Map<String, Object> newData = new LinkedHashMap<>();
        Map<String, Object> b = snapshot(before);
        Map<String, Object> a = snapshot(after);
        a.forEach((k, value) -> {
            if (!Objects.equals(b.get(k), value)) {
                oldData.put(k, b.get(k));
                newData.put(k, value);
            }
        });
        if (!newData.isEmpty()) {
            audit.record(AuditEntry.of("UPDATE", "schools", schoolId, schoolId, oldData, newData));
        }
        return after;
    }

    /**
     * 가르치는 단계 교체.
     * Replaces the levels a school teaches.
     *
     * @param schoolId school ID
     * @param levelIds level IDs (1–3)
     * @return the school
     */
    // req: API-SCH-05
    @Transactional
    public SchoolDetail replaceLevels(long schoolId, Set<Integer> levelIds) {
        guard.require(SCHOOL_MANAGE);
        SchoolDetail before = detail(schoolId);
        validateLevels(levelIds);
        jdbc.sql("delete from school_levels where school_id = ?").param(schoolId).update();
        saveLevels(schoolId, levelIds);
        audit.record(AuditEntry.of("UPDATE", "school_levels", schoolId, schoolId,
                Map.of("levelIds", before.levelIds()), Map.of("levelIds", new TreeSet<>(levelIds))));
        return detail(schoolId);
    }

    // ------------------------------------------------------------------------------------------------

    private SchoolDetail detail(long schoolId) {
        List<String> levels = jdbc.sql("select level_id from school_levels where school_id = ? order by level_id")
                .param(schoolId).query(String.class).list();
        return jdbc.sql("""
                        select s.id, s.emis_code, s.name_kh, s.name_en, s.district_id, d.province_id, s.commune_id,
                               s.village, s.phone, s.email, s.is_active, s.version
                        from schools s join districts d on d.id = s.district_id where s.id = ?""")
                .param(schoolId)
                .query((rs, n) -> new SchoolDetail(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
                        rs.getString(10), rs.getBoolean(11), levels, rs.getInt(12)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private void validateLocation(Long districtId, Long communeId) {
        if (districtId == null || jdbc.sql("select count(*) from districts where id = ?").param(districtId)
                .query(Integer.class).single() == 0) {
            throw fieldError("districtId", FieldErrorCode.INVALID_VALUE);
        }
        if (communeId != null && jdbc.sql("select count(*) from communes where id = ? and district_id = ?")
                .param(communeId).param(districtId).query(Integer.class).single() == 0) {
            throw fieldError("communeId", FieldErrorCode.INVALID_VALUE);
        }
    }

    private static void validateLevels(Set<Integer> levelIds) {
        if (levelIds == null || levelIds.isEmpty()) {
            throw fieldError("levelIds", FieldErrorCode.REQUIRED);
        }
        if (!Set.of(1, 2, 3).containsAll(levelIds)) {
            throw fieldError("levelIds", FieldErrorCode.INVALID_VALUE);
        }
    }

    private void requireUniqueEmis(String emis, Long exceptSchoolId) {
        if (emis == null || emis.isBlank()) {
            return;
        }
        int n = jdbc.sql("select count(*) from schools where emis_code = ? and id <> ?")
                .param(emis).param(exceptSchoolId == null ? -1L : exceptSchoolId).query(Integer.class).single();
        if (n > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "EMIS", "value", emis));
        }
    }

    private void saveLevels(long schoolId, Set<Integer> levelIds) {
        for (Integer level : new TreeSet<>(levelIds)) {
            jdbc.sql("insert into school_levels (school_id, level_id) values (?, ?)")
                    .param(schoolId).param(level).update();
        }
    }

    private static Map<String, Object> snapshot(SchoolDetail s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("emisCode", s.emisCode());
        m.put("nameKh", s.nameKh());
        m.put("nameEn", s.nameEn());
        m.put("districtId", s.districtId());
        m.put("communeId", s.communeId());
        m.put("village", s.village());
        m.put("phone", s.phone());
        m.put("email", s.email());
        m.put("active", s.active());
        return m;
    }

    private static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static Long parse(String id) {
        return id == null ? null : Long.valueOf(id);
    }

    private static String in(String column, Set<Long> ids, List<Object> params) {
        if (ids.isEmpty()) {
            return "1 = 0";
        }
        StringBuilder sb = new StringBuilder(column).append(" in (");
        int i = 0;
        for (Long id : ids) {
            sb.append(i++ == 0 ? "?" : ", ?");
            params.add(id);
        }
        return sb.append(')').toString();
    }
}
