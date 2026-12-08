package kh.sms.academic.application;

import static kh.sms.academic.application.CalendarService.fieldError;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.cache.CacheSpec;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.security.AccessGuard;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 수업일: 수업 요일(기본 월–토)과 국가 공휴일. 전국 공통, 캐시 24시간.
 * School days: the days of the week with classes (Monday–Saturday, a setting) and the national public holidays.
 * National data kept by the super admin; read by attendance and monthly totals (cached 24 h).
 */
// req: PM decision 2026-12-07 (Mon–Sat + holidays), FR-ATT-004, FR-ATT-006, S3-T05
@Service
public class SchoolDaysService {

    static final String CACHE = "school-calendar";
    static final String SETTING = "school_week_days";

    /**
     * 공휴일.
     * A national public holiday.
     *
     * @param id     ID
     * @param date   date (ISO)
     * @param nameKh Khmer name
     * @param nameEn English name
     */
    public record Holiday(String id, String date, String nameKh, String nameEn) {
    }

    /**
     * 수업 요일 + 공휴일 (캐시 값). 수업일 판단은 여기서 (DB 조회 없음).
     * School week and holidays (cache value). The school-day check works on this value, without a database query.
     *
     * @param weekDays ISO days with classes (1 = Monday … 7 = Sunday)
     * @param holidays all holidays, by date
     */
    public record SchoolCalendar(List<Integer> weekDays, List<Holiday> holidays) {

        /**
         * 수업일 여부.
         * Tells whether there are classes on the date (a week day with classes and not a holiday).
         *
         * @param date the date
         * @return {@code true} on a school day
         */
        public boolean isSchoolDay(LocalDate date) {
            if (!weekDays.contains(date.getDayOfWeek().getValue())) {
                return false;
            }
            String iso = date.toString();
            return holidays.stream().noneMatch(h -> h.date().equals(iso));
        }
    }

    /** 캐시 정의. Cache definition. */
    @Configuration(proxyBeanMethods = false)
    static class Caches {
        @Bean
        CacheSpec schoolCalendarCache() {
            return new CacheSpec(CACHE, Duration.ofHours(24), SchoolCalendar.class);
        }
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
    public SchoolDaysService(JdbcClient jdbc, AccessGuard guard, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
    }

    /**
     * 수업 요일과 공휴일 (캐시).
     * The school week and all holidays (cached).
     *
     * @return the calendar
     */
    // req: S3-T05
    @Cacheable(cacheNames = CACHE, key = "'all'")
    @Transactional(readOnly = true)
    public SchoolCalendar calendar() {
        String setting = jdbc.sql("select setting_value from system_settings where setting_key = ?").param(SETTING)
                .query(String.class).optional().orElse("1,2,3,4,5,6");
        List<Integer> weekDays = Arrays.stream(setting.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(Integer::valueOf).sorted().toList();
        List<Holiday> holidays = jdbc.sql("select id, holiday_date, name_kh, name_en from holidays order by holiday_date")
                .query((rs, n) -> new Holiday(rs.getString(1), rs.getDate(2).toLocalDate().toString(), rs.getString(3),
                        rs.getString(4)))
                .list();
        return new SchoolCalendar(weekDays, holidays);
    }

    /**
     * 수업 요일 변경 (전국 관리자).
     * Changes the days of the week with classes (nationwide SYSTEM_ADMIN).
     *
     * @param weekDays ISO days 1–7, at least one
     * @return the calendar
     */
    // req: PM decision 2026-12-07 (a setting)
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    @Transactional
    public SchoolCalendar setWeekDays(Set<Integer> weekDays) {
        guard.requireNationwide("SYSTEM_ADMIN");
        if (weekDays == null || weekDays.isEmpty() || weekDays.stream().anyMatch(d -> d == null || d < 1 || d > 7)) {
            throw fieldError("weekDays", FieldErrorCode.INVALID_VALUE);
        }
        String before = jdbc.sql("select setting_value from system_settings where setting_key = ?").param(SETTING)
                .query(String.class).optional().orElse("");
        String value = new TreeSet<>(weekDays).stream().map(String::valueOf).collect(Collectors.joining(","));
        jdbc.sql("update system_settings set setting_value = ?, updated_at = current_timestamp where setting_key = ?")
                .param(value).param(SETTING).update();
        audit.record(AuditEntry.of("UPDATE", "system_settings", null, null, Map.of(SETTING, before),
                Map.of(SETTING, value)));
        return uncached();
    }

    /**
     * 공휴일 추가 (전국 역할, 날짜 고유).
     * Adds a national holiday (nationwide CALENDAR_MANAGE); one per date.
     *
     * @param date   date
     * @param nameKh Khmer name
     * @param nameEn English name
     * @return the calendar
     */
    // req: S3-T05
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    @Transactional
    public SchoolCalendar addHoliday(LocalDate date, String nameKh, String nameEn) {
        guard.requireNationwide("CALENDAR_MANAGE");
        if (jdbc.sql("select count(*) from holidays where holiday_date = ?").param(date).query(Integer.class)
                .single() > 0) {
            throw new ApiException(ErrorCode.DUPLICATE_CODE, Map.of("field", "date", "value", date.toString()));
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("insert into holidays (holiday_date, name_kh, name_en) values (?, ?, ?)")
                .param(date).param(nameKh.trim()).param(nameEn.trim()).update(keys, "id");
        audit.record(AuditEntry.of("INSERT", "holidays", keys.getKeyAs(Number.class).longValue(), null, null,
                Map.of("date", date.toString(), "nameEn", nameEn.trim())));
        return uncached();
    }

    /**
     * 공휴일 삭제.
     * Removes a holiday (nationwide CALENDAR_MANAGE).
     *
     * @param id holiday ID
     * @return the calendar
     */
    // req: S3-T05
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    @Transactional
    public SchoolCalendar deleteHoliday(long id) {
        guard.requireNationwide("CALENDAR_MANAGE");
        Holiday before = uncached().holidays().stream().filter(h -> h.id().equals(String.valueOf(id))).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        jdbc.sql("delete from holidays where id = ?").param(id).update();
        audit.record(AuditEntry.of("DELETE", "holidays", id, null,
                Map.of("date", before.date(), "nameEn", before.nameEn()), null));
        return uncached();
    }

    /** Reads the calendar without the cache (inside a write, after the change). */
    private SchoolCalendar uncached() {
        return calendar();
    }
}
