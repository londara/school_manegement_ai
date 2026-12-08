package kh.sms.academic.application;

import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.cache.CacheSpec;
import kh.sms.shared.db.DatabaseKind;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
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
 * 학사 일정: 학년도(현재 학년도 1개), 학기, 평가 기간. 전국 공통 데이터.
 * Academic calendar: years (exactly one current), semesters and assessment periods. National data: everyone
 * logged in reads it (cached 24 h); only nationwide roles change it.
 */
// req: FR-ADM-005, BR-064, API-CAL-01..05, API §6.3
@Service
public class CalendarService {

    static final String CALENDAR_MANAGE = "CALENDAR_MANAGE";
    static final String SYSTEM_ADMIN = "SYSTEM_ADMIN";
    static final String YEARS_CACHE = "academic-years";
    static final String YEAR_CACHE = "academic-year-calendar";

    /** 평가 유형. Assessment period types. */
    public static final List<String> PERIOD_TYPES = List.of("MONTHLY_TEST", "SEMESTER_EXAM");

    /**
     * 학년도.
     * Academic year.
     *
     * @param id        ID
     * @param name      name, e.g. 2025-2026
     * @param startDate first day (ISO)
     * @param endDate   last day (ISO)
     * @param current   the current year
     */
    public record Year(String id, String name, String startDate, String endDate, boolean current) {
    }

    /**
     * 학년도 목록 (캐시 값).
     * All years (cache value).
     *
     * @param items years, newest first
     */
    public record Years(List<Year> items) {
    }

    /**
     * 학기.
     * Semester.
     *
     * @param id        ID
     * @param number    1 or 2
     * @param startDate first day
     * @param endDate   last day
     */
    public record Semester(String id, int number, String startDate, String endDate) {
    }

    /**
     * 평가 기간 (월말 시험, 학기 시험).
     * Assessment period: a monthly test or a semester exam.
     *
     * @param id         ID
     * @param semesterId semester
     * @param periodType MONTHLY_TEST or SEMESTER_EXAM
     * @param month      month of a monthly test (1–12), else {@code null}
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param sortOrder  display order
     * @param locked     locked (scores can no longer change)
     */
    public record Period(String id, String semesterId, String periodType, Integer month, String nameKh,
            String nameEn, int sortOrder, boolean locked) {
    }

    /**
     * 학년도 일정 (캐시 값).
     * Semesters and periods of one year (cache value).
     *
     * @param semesters semesters
     * @param periods   assessment periods in display order
     */
    public record YearCalendar(List<Semester> semesters, List<Period> periods) {
    }

    /**
     * 평가 기간 생성 값.
     * Values of a new assessment period.
     *
     * @param semesterId semester (must belong to the year)
     * @param periodType MONTHLY_TEST or SEMESTER_EXAM
     * @param month      month for a monthly test
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param sortOrder  display order
     */
    public record PeriodValues(long semesterId, String periodType, Integer month, String nameKh, String nameEn,
            Integer sortOrder) {
    }

    /** 캐시 정의. Cache definitions. */
    @Configuration(proxyBeanMethods = false)
    static class Caches {
        @Bean
        CacheSpec academicYearsCache() {
            return new CacheSpec(YEARS_CACHE, Duration.ofHours(24), Years.class);
        }

        @Bean
        CacheSpec academicYearCalendarCache() {
            return new CacheSpec(YEAR_CACHE, Duration.ofHours(24), YearCalendar.class);
        }
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final DatabaseKind database;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc     JDBC client
     * @param guard    access guard
     * @param audit    audit log
     * @param database database kind (partitions exist on PostgreSQL only)
     */
    public CalendarService(JdbcClient jdbc, AccessGuard guard, AuditService audit, DatabaseKind database) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.database = database;
    }

    /**
     * 모든 학년도 (최신 먼저, 캐시).
     * All years, newest first (cached).
     *
     * @return the years
     */
    // req: API-CAL-01
    @Cacheable(cacheNames = YEARS_CACHE, key = "'all'")
    @Transactional(readOnly = true)
    public Years years() {
        return new Years(jdbc.sql("""
                        select id, name, start_date, end_date, is_current from academic_years
                        order by start_date desc""")
                .query((rs, n) -> new Year(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate().toString(),
                        rs.getDate(4).toLocalDate().toString(), rs.getBoolean(5)))
                .list());
    }

    /**
     * 현재 학년도 ID. 없으면 NO_CURRENT_YEAR.
     * ID of the current year; {@code NO_CURRENT_YEAR} when none is set (used by classes, scores …).
     *
     * @return the year ID
     */
    // req: BR-064
    @Transactional(readOnly = true)
    public long currentYearId() {
        return jdbc.sql("select id from academic_years where is_current").query(Long.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NO_CURRENT_YEAR));
    }

    /**
     * 학년도 생성 (전국 역할). 날짜가 다른 학년도와 겹치면 안 됨.
     * Creates a year (nationwide roles); its dates may not overlap another year.
     *
     * @param name  name, e.g. 2025-2026
     * @param start first day
     * @param end   last day
     * @return the year
     */
    // req: API-CAL-02, FR-ADM-005
    @CacheEvict(cacheNames = YEARS_CACHE, allEntries = true)
    @Transactional
    public Year createYear(String name, LocalDate start, LocalDate end) {
        guard.requireNationwide(CALENDAR_MANAGE);
        requireRange(start, end);
        if (jdbc.sql("select count(*) from academic_years where name = ?").param(name).query(Integer.class)
                .single() > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "name", "value", name));
        }
        jdbc.sql("select name from academic_years where start_date <= ? and end_date >= ? order by start_date")
                .param(end).param(start).query(String.class).list().stream().findFirst()
                .ifPresent(other -> {
                    throw new ApiException(ErrorCode.ACADEMIC_YEAR_OVERLAP, Map.of("name", other));
                });
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("insert into academic_years (name, start_date, end_date) values (?, ?, ?)")
                .param(name).param(start).param(end).update(keys, "id");
        long id = keys.getKeyAs(Number.class).longValue();
        if (database.postgres()) {
            // the year's partitions: attendance, score sheets, scores, results (V68, V70, NFR-SCALE-04);
            // owner-rights function, no DDL for the app role
            jdbc.sql("select ensure_year_partitions(cast(? as integer))").param(id).query((rs, n) -> 1).list();
        }
        audit.record(AuditEntry.of("INSERT", "academic_years", id, null, null,
                values("name", name, "startDate", start.toString(), "endDate", end.toString())));
        return year(id);
    }

    /**
     * 현재 학년도로 지정 (이전 현재 학년도는 해제).
     * Makes the year the only current one (SYSTEM_ADMIN); the previous current year is cleared in the same
     * transaction and the partial unique index guarantees there is never more than one.
     *
     * @param yearId year ID
     * @return the year
     */
    // req: API-CAL-03, BR-064
    @CacheEvict(cacheNames = YEARS_CACHE, allEntries = true)
    @Transactional
    public Year setCurrent(long yearId) {
        guard.requireNationwide(SYSTEM_ADMIN);
        Year target = year(yearId);
        if (target.current()) {
            return target;
        }
        String previous = jdbc.sql("select name from academic_years where is_current").query(String.class)
                .optional().orElse(null);
        jdbc.sql("update academic_years set is_current = false, version = version + 1 where is_current").update();
        jdbc.sql("update academic_years set is_current = true, version = version + 1 where id = ?")
                .param(yearId).update();
        audit.record(AuditEntry.of("UPDATE", "academic_years", yearId, null, values("current", previous),
                values("current", target.name())));
        return year(yearId);
    }

    /**
     * 학년도의 학기와 평가 기간 (캐시).
     * Semesters and periods of a year (cached).
     *
     * @param yearId year ID
     * @return the calendar
     */
    // req: API-CAL-04, API-CAL-05
    @Cacheable(cacheNames = YEAR_CACHE, key = "#yearId")
    @Transactional(readOnly = true)
    public YearCalendar calendar(long yearId) {
        year(yearId);
        List<Semester> semesters = jdbc.sql("""
                        select id, number, start_date, end_date from semesters where academic_year_id = ?
                        order by number""")
                .param(yearId)
                .query((rs, n) -> new Semester(rs.getString(1), rs.getInt(2), rs.getDate(3).toLocalDate().toString(),
                        rs.getDate(4).toLocalDate().toString()))
                .list();
        List<Period> periods = jdbc.sql("""
                        select id, semester_id, period_type, period_month, name_kh, name_en, sort_order, is_locked
                        from assessment_periods where academic_year_id = ? order by sort_order, id""")
                .param(yearId)
                .query((rs, n) -> new Period(rs.getString(1), rs.getString(2), rs.getString(3),
                        (Integer) rs.getObject(4, Integer.class), rs.getString(5), rs.getString(6), rs.getInt(7),
                        rs.getBoolean(8)))
                .list();
        return new YearCalendar(semesters, periods);
    }

    /**
     * 학기 생성 (학년도 안, 학기끼리 겹치지 않음).
     * Creates semester 1 or 2 inside the year's dates, not overlapping the other semester.
     *
     * @param yearId year ID
     * @param number 1 or 2
     * @param start  first day
     * @param end    last day
     * @return the year's calendar
     */
    // req: API-CAL-04, FR-ADM-005
    @CacheEvict(cacheNames = YEAR_CACHE, key = "#yearId")
    @Transactional
    public YearCalendar createSemester(long yearId, int number, LocalDate start, LocalDate end) {
        guard.requireNationwide(CALENDAR_MANAGE);
        Year year = year(yearId);
        requireRange(start, end);
        if (number != 1 && number != 2) {
            throw fieldError("number", FieldErrorCode.INVALID_VALUE);
        }
        if (start.isBefore(LocalDate.parse(year.startDate())) || end.isAfter(LocalDate.parse(year.endDate()))) {
            throw fieldError("startDate", FieldErrorCode.INVALID_DATE);
        }
        if (jdbc.sql("select count(*) from semesters where academic_year_id = ? and number = ?")
                .param(yearId).param(number).query(Integer.class).single() > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "number", "value", number));
        }
        if (jdbc.sql("select count(*) from semesters where academic_year_id = ? and start_date <= ? and end_date >= ?")
                .param(yearId).param(end).param(start).query(Integer.class).single() > 0) {
            throw fieldError("startDate", FieldErrorCode.INVALID_DATE);
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("insert into semesters (academic_year_id, number, start_date, end_date) values (?, ?, ?, ?)")
                .param(yearId).param(number).param(start).param(end).update(keys, "id");
        audit.record(AuditEntry.of("INSERT", "semesters", keys.getKeyAs(Number.class).longValue(), null, null,
                values("academicYearId", yearId, "number", number, "startDate", start.toString(),
                        "endDate", end.toString())));
        return calendar(yearId);
    }

    /**
     * 평가 기간 생성. 월말 시험은 월 필수, 학기 시험은 학기당 1개.
     * Creates an assessment period. Monthly tests need a month (no two tests for the same month in a semester);
     * a semester has one semester exam.
     *
     * @param yearId year ID
     * @param v      values
     * @return the year's calendar
     */
    // req: API-CAL-05, FR-ADM-005
    @CacheEvict(cacheNames = YEAR_CACHE, key = "#yearId")
    @Transactional
    public YearCalendar createPeriod(long yearId, PeriodValues v) {
        guard.requireNationwide(CALENDAR_MANAGE);
        year(yearId);
        if (!PERIOD_TYPES.contains(v.periodType())) {
            throw fieldError("periodType", FieldErrorCode.INVALID_VALUE);
        }
        boolean monthly = "MONTHLY_TEST".equals(v.periodType());
        if (monthly && (v.month() == null || v.month() < 1 || v.month() > 12)) {
            throw fieldError("month", v.month() == null ? FieldErrorCode.REQUIRED : FieldErrorCode.INVALID_VALUE);
        }
        Integer month = monthly ? v.month() : null;
        if (jdbc.sql("select count(*) from semesters where id = ? and academic_year_id = ?")
                .param(v.semesterId()).param(yearId).query(Integer.class).single() == 0) {
            throw fieldError("semesterId", FieldErrorCode.INVALID_VALUE);
        }
        int duplicates = monthly
                ? jdbc.sql("select count(*) from assessment_periods where semester_id = ? and period_type = ?"
                        + " and period_month = ?").param(v.semesterId()).param(v.periodType()).param(month)
                        .query(Integer.class).single()
                : jdbc.sql("select count(*) from assessment_periods where semester_id = ? and period_type = ?")
                        .param(v.semesterId()).param(v.periodType()).query(Integer.class).single();
        if (duplicates > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE,
                    Map.of("field", monthly ? "month" : "periodType", "value", monthly ? month : v.periodType()));
        }
        int sortOrder = v.sortOrder() != null ? v.sortOrder()
                : jdbc.sql("select coalesce(max(sort_order), 0) + 1 from assessment_periods where academic_year_id = ?")
                        .param(yearId).query(Integer.class).single();
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        insert into assessment_periods (academic_year_id, semester_id, period_type, period_month,
                                                        name_kh, name_en, sort_order)
                        values (?, ?, ?, ?, ?, ?, ?)""")
                .param(yearId).param(v.semesterId()).param(v.periodType()).param(month).param(v.nameKh())
                .param(v.nameEn()).param(sortOrder)
                .update(keys, "id");
        audit.record(AuditEntry.of("INSERT", "assessment_periods", keys.getKeyAs(Number.class).longValue(), null,
                null, values("academicYearId", yearId, "semesterId", v.semesterId(), "periodType", v.periodType(),
                        "month", month, "nameEn", v.nameEn())));
        return calendar(yearId);
    }

    // ------------------------------------------------------------------------------------------------

    Year year(long yearId) {
        return jdbc.sql("select id, name, start_date, end_date, is_current from academic_years where id = ?")
                .param(yearId)
                .query((rs, n) -> new Year(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate().toString(),
                        rs.getDate(4).toLocalDate().toString(), rs.getBoolean(5)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private static void requireRange(LocalDate start, LocalDate end) {
        if (!end.isAfter(start)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
        }
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }

    static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }
}
