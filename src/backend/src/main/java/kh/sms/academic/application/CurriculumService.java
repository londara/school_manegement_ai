package kh.sms.academic.application;

import static kh.sms.academic.application.CalendarService.fieldError;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.cache.CacheSpec;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.security.AccessGuard;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 교육과정: 과목, 학년·계열별 과목(만점·가중치·순서), 학년도 복사, 평어 구간.
 * Curriculum: subjects, the subjects of a grade (and track) per year with max score, coefficient and report
 * order, copying a year's rules to the next year, and mention bands. National data: cached 24 h, changed only
 * by nationwide roles holding CURRICULUM_MANAGE (super admin, ministry).
 */
// req: FR-ADM-006, FR-ADM-007, BR-030, BR-037, EXT-003, API-CUR-01..06, API §6.3
@Service
public class CurriculumService {

    static final String CURRICULUM_MANAGE = "CURRICULUM_MANAGE";
    static final String SUBJECTS_CACHE = "subjects";
    static final String CURRICULUM_CACHE = "curriculum";
    static final String MENTIONS_CACHE = "mention-rules";
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /**
     * 과목.
     * Subject.
     *
     * @param id      ID
     * @param code    code (MATH, KHMER …)
     * @param nameKh  Khmer name
     * @param nameEn  English name
     * @param active  in use
     * @param version version for optimistic locking
     */
    public record Subject(String id, String code, String nameKh, String nameEn, boolean active, int version) {
    }

    /**
     * 과목 목록 (캐시 값).
     * All subjects (cache value).
     *
     * @param items subjects by code
     */
    public record Subjects(List<Subject> items) {
    }

    /**
     * 학년 교육과정의 과목 1개.
     * One subject of a grade's curriculum.
     *
     * @param subjectId        subject
     * @param subjectCode      subject code
     * @param nameKh           Khmer name
     * @param nameEn           English name
     * @param maxScore         maximum score
     * @param coefficient      weight in the average
     * @param hoursPerWeek     hours per week (optional)
     * @param countedInAverage counted in the average
     * @param sortOrder        order on the report book
     */
    public record CurriculumItem(String subjectId, String subjectCode, String nameKh, String nameEn,
            BigDecimal maxScore, BigDecimal coefficient, BigDecimal hoursPerWeek, boolean countedInAverage,
            int sortOrder) {
    }

    /**
     * 학년 교육과정 (캐시 값).
     * Curriculum of one year / grade / track (cache value).
     *
     * @param academicYearId year
     * @param gradeId        grade 1–12
     * @param trackId        track or {@code null}
     * @param items          subjects in report order
     */
    public record Curriculum(String academicYearId, int gradeId, String trackId, List<CurriculumItem> items) {
    }

    /**
     * 교육과정 교체 입력 1행.
     * One row of a curriculum replacement.
     *
     * @param subjectId        subject
     * @param maxScore         maximum score (&gt; 0)
     * @param coefficient      weight (&gt; 0, default 1)
     * @param hoursPerWeek     hours per week
     * @param countedInAverage counted in the average (default true)
     * @param sortOrder        report order (default = position in the list)
     */
    public record CurriculumInput(long subjectId, BigDecimal maxScore, BigDecimal coefficient,
            BigDecimal hoursPerWeek, Boolean countedInAverage, Integer sortOrder) {
    }

    /**
     * 평어 구간. min 이상 ~ 다음 구간 min 미만 (마지막 구간은 100 포함).
     * Mention band: from {@code minPercent} (inclusive) up to the next band's minimum; the top band includes 100.
     *
     * @param minPercent  lower bound (inclusive)
     * @param maxPercent  upper bound (= next band's minimum, or 100)
     * @param mentionKh   Khmer mention
     * @param mentionEn   English mention
     * @param letterGrade letter grade (A–F)
     * @param passing     a passing mention
     */
    public record MentionBand(BigDecimal minPercent, BigDecimal maxPercent, String mentionKh, String mentionEn,
            String letterGrade, boolean passing) {
    }

    /**
     * 평어 구간 목록 (캐시 값).
     * Mention bands of a year and level (cache value).
     *
     * @param academicYearId year
     * @param levelId        level
     * @param items          bands from 0 up to 100
     */
    public record MentionBands(String academicYearId, int levelId, List<MentionBand> items) {
    }

    /**
     * 복사 결과.
     * Result of a copy.
     *
     * @param curriculumRows curriculum rows copied
     * @param mentionRows    mention bands copied
     */
    public record CopyResult(int curriculumRows, int mentionRows) {
    }

    /** 캐시 정의. Cache definitions. */
    @Configuration(proxyBeanMethods = false)
    static class Caches {
        @Bean
        CacheSpec subjectsCache() {
            return new CacheSpec(SUBJECTS_CACHE, Duration.ofHours(24), Subjects.class);
        }

        @Bean
        CacheSpec curriculumCache() {
            return new CacheSpec(CURRICULUM_CACHE, Duration.ofHours(24), Curriculum.class);
        }

        @Bean
        CacheSpec mentionRulesCache() {
            return new CacheSpec(MENTIONS_CACHE, Duration.ofHours(24), MentionBands.class);
        }
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final CalendarService calendar;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc     JDBC client
     * @param guard    access guard
     * @param audit    audit log
     * @param calendar calendar (year lookup)
     */
    public CurriculumService(JdbcClient jdbc, AccessGuard guard, AuditService audit, CalendarService calendar) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.calendar = calendar;
    }

    // ---------------------------------------------------------------------------------------------
    // Subjects
    // ---------------------------------------------------------------------------------------------

    /**
     * 모든 과목 (캐시).
     * All subjects (cached).
     *
     * @return subjects ordered by code
     */
    // req: API-CUR-01
    @Cacheable(cacheNames = SUBJECTS_CACHE, key = "'all'")
    @Transactional(readOnly = true)
    public Subjects subjects() {
        return new Subjects(jdbc.sql("select id, code, name_kh, name_en, is_active, version from subjects order by code")
                .query((rs, n) -> new Subject(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5), rs.getInt(6)))
                .list());
    }

    /**
     * 과목 생성 (코드는 대문자, 고유).
     * Creates a subject; the code is stored upper-case and must be unique.
     *
     * @param code   code
     * @param nameKh Khmer name
     * @param nameEn English name
     * @return the subject
     */
    // req: API-CUR-02, FR-ADM-006
    @CacheEvict(cacheNames = SUBJECTS_CACHE, allEntries = true)
    @Transactional
    public Subject createSubject(String code, String nameKh, String nameEn) {
        guard.requireNationwide(CURRICULUM_MANAGE);
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        if (jdbc.sql("select count(*) from subjects where code = ?").param(normalized).query(Integer.class)
                .single() > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "code", "value", normalized));
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("insert into subjects (code, name_kh, name_en) values (?, ?, ?)")
                .param(normalized).param(nameKh).param(nameEn).update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        Subject created = subject(id);
        audit.record(AuditEntry.of("INSERT", "subjects", id, null, null, snapshot(created)));
        return created;
    }

    /**
     * 과목 수정 (버전 확인; null = 그대로). 사용 중인 과목은 삭제 대신 비활성화.
     * Updates a subject with optimistic locking ({@code null} keeps a value). Subjects are never deleted;
     * they are made inactive instead.
     *
     * @param id      subject ID
     * @param version version the client saw
     * @param nameKh  Khmer name
     * @param nameEn  English name
     * @param active  active flag
     * @return the subject
     */
    // req: API-CUR-02
    @Caching(evict = {
        @CacheEvict(cacheNames = SUBJECTS_CACHE, allEntries = true),
        @CacheEvict(cacheNames = CURRICULUM_CACHE, allEntries = true)
    })
    @Transactional
    public Subject updateSubject(long id, int version, String nameKh, String nameEn, Boolean active) {
        guard.requireNationwide(CURRICULUM_MANAGE);
        Subject before = subject(id);
        int rows = jdbc.sql("""
                        update subjects set name_kh = ?, name_en = ?, is_active = ?, version = version + 1
                        where id = ? and version = ?""")
                .param(nameKh != null ? nameKh : before.nameKh())
                .param(nameEn != null ? nameEn : before.nameEn())
                .param(active != null ? active : before.active())
                .param(id).param(version)
                .update();
        if (rows == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        Subject after = subject(id);
        audit.record(AuditEntry.of("UPDATE", "subjects", id, null, snapshot(before), snapshot(after)));
        return after;
    }

    // ---------------------------------------------------------------------------------------------
    // Curriculum per year / grade / track
    // ---------------------------------------------------------------------------------------------

    /**
     * 학년(계열) 교육과정 (캐시).
     * Subjects of a grade (and track) in a year, in report order (cached).
     *
     * @param yearId  year
     * @param gradeId grade 1–12
     * @param trackId track (grades 10–12) or {@code null}
     * @return the curriculum
     */
    // req: API-CUR-03, BR-030
    @Cacheable(cacheNames = CURRICULUM_CACHE, key = "#yearId + ':' + #gradeId + ':' + #trackId")
    @Transactional(readOnly = true)
    public Curriculum curriculum(long yearId, int gradeId, Integer trackId) {
        List<Object> params = new ArrayList<>(List.of(yearId, gradeId));
        String trackClause = trackId == null ? "cs.track_id is null" : "cs.track_id = ?";
        if (trackId != null) {
            params.add(trackId);
        }
        List<CurriculumItem> items = jdbc.sql("""
                        select s.id, s.code, s.name_kh, s.name_en, cs.max_score, cs.coefficient, cs.hours_per_week,
                               cs.is_counted_in_average, cs.sort_order
                        from curriculum_subjects cs join subjects s on s.id = cs.subject_id
                        where cs.academic_year_id = ? and cs.grade_id = ?""" + " and " + trackClause + " order by cs.sort_order, s.code")
                .params(params)
                .query((rs, n) -> new CurriculumItem(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7),
                        rs.getBoolean(8), rs.getInt(9)))
                .list();
        return new Curriculum(String.valueOf(yearId), gradeId, trackId == null ? null : String.valueOf(trackId),
                items);
    }

    /**
     * 학년(계열) 교육과정 교체. 10–12학년은 계열 필수, 그 외 학년은 계열 없음 (EXT-003).
     * Replaces the subjects of a grade (and track) in a year. Grades with tracks (10–12, stored as data in
     * {@code grades.has_tracks}) need a track; other grades must not have one.
     *
     * <p>Removing a subject that already has scores will fail with {@code CURRICULUM_IN_USE} once scores
     * exist (Sprint 3); until then nothing references the rows.
     *
     * @param yearId  year
     * @param gradeId grade
     * @param trackId track or {@code null}
     * @param inputs  the new list (may be empty)
     * @return the curriculum
     */
    // req: API-CUR-04, BR-030, EXT-003
    @CacheEvict(cacheNames = CURRICULUM_CACHE, key = "#yearId + ':' + #gradeId + ':' + #trackId")
    @Transactional
    public Curriculum replaceCurriculum(long yearId, int gradeId, Integer trackId, List<CurriculumInput> inputs) {
        guard.requireNationwide(CURRICULUM_MANAGE);
        calendar.year(yearId);
        requireGradeAndTrack(gradeId, trackId);
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < inputs.size(); i++) {
            CurriculumInput in = inputs.get(i);
            if (!seen.add(in.subjectId())) {
                throw fieldError("items[" + i + "].subjectId", FieldErrorCode.INVALID_VALUE);
            }
            if (jdbc.sql("select count(*) from subjects where id = ? and is_active").param(in.subjectId())
                    .query(Integer.class).single() == 0) {
                throw fieldError("items[" + i + "].subjectId", FieldErrorCode.INVALID_VALUE);
            }
            if (in.maxScore() == null || in.maxScore().signum() <= 0) {
                throw fieldError("items[" + i + "].maxScore", FieldErrorCode.MIN_VALUE);
            }
            if (in.coefficient() != null && in.coefficient().signum() <= 0) {
                throw fieldError("items[" + i + "].coefficient", FieldErrorCode.MIN_VALUE);
            }
        }
        Curriculum before = curriculum(yearId, gradeId, trackId);
        if (trackId == null) {
            jdbc.sql("delete from curriculum_subjects where academic_year_id = ? and grade_id = ? and track_id is null")
                    .param(yearId).param(gradeId).update();
        } else {
            jdbc.sql("delete from curriculum_subjects where academic_year_id = ? and grade_id = ? and track_id = ?")
                    .param(yearId).param(gradeId).param(trackId).update();
        }
        for (int i = 0; i < inputs.size(); i++) {
            CurriculumInput in = inputs.get(i);
            jdbc.sql("""
                            insert into curriculum_subjects (academic_year_id, grade_id, track_id, subject_id, max_score,
                                                             coefficient, hours_per_week, is_counted_in_average,
                                                             sort_order)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .param(yearId).param(gradeId).param(trackId).param(in.subjectId()).param(in.maxScore())
                    .param(in.coefficient() != null ? in.coefficient() : BigDecimal.ONE)
                    .param(in.hoursPerWeek())
                    .param(in.countedInAverage() == null || in.countedInAverage())
                    .param(in.sortOrder() != null ? in.sortOrder() : i + 1)
                    .update();
        }
        Curriculum after = curriculum(yearId, gradeId, trackId);
        audit.record(AuditEntry.of("UPDATE", "curriculum_subjects", yearId, null,
                Map.of("gradeId", gradeId, "trackId", String.valueOf(trackId), "items", summary(before)),
                Map.of("gradeId", gradeId, "trackId", String.valueOf(trackId), "items", summary(after))));
        return after;
    }

    /**
     * 학년도 규칙 복사 (대상에 이미 있는 행은 건너뜀).
     * Copies all curriculum rows and mention bands of one year to another; rows that already exist in the
     * target year are kept as they are, so the copy can be run again safely.
     *
     * @param fromYearId source year
     * @param toYearId   target year
     * @return how many rows were copied
     */
    // req: API-CUR-05, FR-ADM-006
    @Caching(evict = {
        @CacheEvict(cacheNames = CURRICULUM_CACHE, allEntries = true),
        @CacheEvict(cacheNames = MENTIONS_CACHE, allEntries = true)
    })
    @Transactional
    public CopyResult copy(long fromYearId, long toYearId) {
        guard.requireNationwide(CURRICULUM_MANAGE);
        if (fromYearId == toYearId) {
            throw fieldError("toYearId", FieldErrorCode.INVALID_VALUE);
        }
        calendar.year(fromYearId);
        calendar.year(toYearId);
        int curriculumRows = jdbc.sql("""
                        insert into curriculum_subjects (academic_year_id, grade_id, track_id, subject_id, max_score,
                                                         coefficient, hours_per_week, is_counted_in_average, sort_order)
                        select ?, c.grade_id, c.track_id, c.subject_id, c.max_score, c.coefficient, c.hours_per_week,
                               c.is_counted_in_average, c.sort_order
                        from curriculum_subjects c
                        where c.academic_year_id = ?
                          and not exists (select 1 from curriculum_subjects t
                                          where t.academic_year_id = ? and t.grade_id = c.grade_id
                                            and t.subject_id = c.subject_id
                                            and (t.track_id = c.track_id or (t.track_id is null and c.track_id is null)))""")
                .param(toYearId).param(fromYearId).param(toYearId)
                .update();
        // Mention bands are copied per level only when the target level has none (bands must stay a whole set).
        int mentionRows = jdbc.sql("""
                        insert into mention_rules (academic_year_id, level_id, min_percent, max_percent, mention_kh,
                                                   mention_en, letter_grade, is_passing)
                        select ?, m.level_id, m.min_percent, m.max_percent, m.mention_kh, m.mention_en, m.letter_grade,
                               m.is_passing
                        from mention_rules m
                        where m.academic_year_id = ?
                          and not exists (select 1 from mention_rules t
                                          where t.academic_year_id = ? and t.level_id = m.level_id)""")
                .param(toYearId).param(fromYearId).param(toYearId)
                .update();
        audit.record(AuditEntry.of("INSERT", "curriculum_subjects", toYearId, null, null,
                Map.of("copiedFromYearId", fromYearId, "curriculumRows", curriculumRows, "mentionRows", mentionRows)));
        return new CopyResult(curriculumRows, mentionRows);
    }

    // ---------------------------------------------------------------------------------------------
    // Mention bands
    // ---------------------------------------------------------------------------------------------

    /**
     * 평어 구간 (캐시).
     * Mention bands of a year and level (cached).
     *
     * @param yearId  year
     * @param levelId level 1–3
     * @return the bands
     */
    // req: API-CUR-06, BR-037
    @Cacheable(cacheNames = MENTIONS_CACHE, key = "#yearId + ':' + #levelId")
    @Transactional(readOnly = true)
    public MentionBands mentionRules(long yearId, int levelId) {
        return new MentionBands(String.valueOf(yearId), levelId, jdbc.sql("""
                        select min_percent, max_percent, mention_kh, mention_en, letter_grade, is_passing
                        from mention_rules where academic_year_id = ? and level_id = ? order by min_percent""")
                .param(yearId).param(levelId)
                .query((rs, n) -> new MentionBand(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getBoolean(6)))
                .list());
    }

    /**
     * 평어 구간 교체. 0–100 을 빈틈·겹침 없이 덮어야 함.
     * Replaces the mention bands; they must cover 0–100 % with no gaps or overlaps
     * ({@code MENTION_BANDS_INVALID}).
     *
     * @param yearId  year
     * @param levelId level
     * @param bands   the new bands (any order)
     * @return the bands
     */
    // req: API-CUR-06, FR-ADM-007, BR-037
    @CacheEvict(cacheNames = MENTIONS_CACHE, key = "#yearId + ':' + #levelId")
    @Transactional
    public MentionBands replaceMentionRules(long yearId, int levelId, List<MentionBand> bands) {
        guard.requireNationwide(CURRICULUM_MANAGE);
        calendar.year(yearId);
        if (jdbc.sql("select count(*) from education_levels where id = ?").param(levelId).query(Integer.class)
                .single() == 0) {
            throw fieldError("levelId", FieldErrorCode.INVALID_VALUE);
        }
        List<MentionBand> sorted = validBands(bands);
        MentionBands before = mentionRules(yearId, levelId);
        jdbc.sql("delete from mention_rules where academic_year_id = ? and level_id = ?")
                .param(yearId).param(levelId).update();
        for (MentionBand b : sorted) {
            jdbc.sql("""
                            insert into mention_rules (academic_year_id, level_id, min_percent, max_percent, mention_kh,
                                                       mention_en, letter_grade, is_passing)
                            values (?, ?, ?, ?, ?, ?, ?, ?)""")
                    .param(yearId).param(levelId).param(b.minPercent()).param(b.maxPercent()).param(b.mentionKh())
                    .param(b.mentionEn()).param(b.letterGrade()).param(b.passing())
                    .update();
        }
        MentionBands after = mentionRules(yearId, levelId);
        audit.record(AuditEntry.of("UPDATE", "mention_rules", yearId, null,
                Map.of("levelId", levelId, "bands", bandSummary(before.items())),
                Map.of("levelId", levelId, "bands", bandSummary(after.items()))));
        return after;
    }

    /**
     * 구간 검사: 첫 구간 0 시작, 각 구간 max = 다음 min, 마지막 100, min &lt; max.
     * Band check: sorted by minimum, the first starts at 0, each band ends where the next begins, the last ends
     * at 100, and every band has min &lt; max.
     *
     * @param bands bands in any order
     * @return the bands sorted by minimum
     */
    // req: BR-037, FR-ADM-007
    static List<MentionBand> validBands(List<MentionBand> bands) {
        if (bands == null || bands.isEmpty()) {
            throw new ApiException(ErrorCode.MENTION_BANDS_INVALID);
        }
        List<MentionBand> sorted = new ArrayList<>(bands);
        for (MentionBand b : sorted) {
            if (b.minPercent() == null || b.maxPercent() == null || b.minPercent().compareTo(b.maxPercent()) >= 0) {
                throw new ApiException(ErrorCode.MENTION_BANDS_INVALID);
            }
        }
        sorted.sort(Comparator.comparing(MentionBand::minPercent));
        if (sorted.getFirst().minPercent().signum() != 0
                || sorted.getLast().maxPercent().compareTo(HUNDRED) != 0) {
            throw new ApiException(ErrorCode.MENTION_BANDS_INVALID);
        }
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i - 1).maxPercent().compareTo(sorted.get(i).minPercent()) != 0) {
                throw new ApiException(ErrorCode.MENTION_BANDS_INVALID);
            }
        }
        return sorted;
    }

    // ------------------------------------------------------------------------------------------------

    private void requireGradeAndTrack(int gradeId, Integer trackId) {
        Boolean hasTracks = jdbc.sql("select has_tracks from grades where id = ?").param(gradeId)
                .query(Boolean.class).optional()
                .orElseThrow(() -> fieldError("gradeId", FieldErrorCode.INVALID_VALUE));
        if (hasTracks && trackId == null) {
            throw fieldError("trackId", FieldErrorCode.REQUIRED);
        }
        if (!hasTracks && trackId != null) {
            throw fieldError("trackId", FieldErrorCode.INVALID_VALUE);
        }
        if (trackId != null && jdbc.sql("select count(*) from tracks where id = ?").param(trackId)
                .query(Integer.class).single() == 0) {
            throw fieldError("trackId", FieldErrorCode.INVALID_VALUE);
        }
    }

    private Subject subject(long id) {
        return jdbc.sql("select id, code, name_kh, name_en, is_active, version from subjects where id = ?")
                .param(id)
                .query((rs, n) -> new Subject(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5), rs.getInt(6)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private static Map<String, Object> snapshot(Subject s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", s.code());
        m.put("nameKh", s.nameKh());
        m.put("nameEn", s.nameEn());
        m.put("active", s.active());
        return m;
    }

    private static List<String> summary(Curriculum c) {
        return c.items().stream().map(i -> i.subjectCode() + " max=" + i.maxScore().stripTrailingZeros()
                .toPlainString() + " coef=" + i.coefficient().stripTrailingZeros().toPlainString()).toList();
    }

    private static List<String> bandSummary(List<MentionBand> bands) {
        return bands.stream().map(b -> b.minPercent().stripTrailingZeros().toPlainString() + "-"
                + b.maxPercent().stripTrailingZeros().toPlainString() + " " + b.letterGrade()).toList();
    }
}
