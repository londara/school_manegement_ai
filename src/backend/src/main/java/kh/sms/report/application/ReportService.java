package kh.sms.report.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.attendance.application.AttendanceService;
import kh.sms.jobs.JobQueue;
import kh.sms.attendance.application.AttendanceService.DailyClass;
import kh.sms.attendance.application.AttendanceService.DailyStatus;
import kh.sms.scores.application.ScoreService;
import kh.sms.scores.application.ScoreService.SchoolOverview;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대시보드와 보고서: 요약 표에서 읽고 {@code dataAsOf} 를 함께 준다; 학교의 "오늘" 수치만 실시간.
 * Dashboards and reports. Everything is read from the nightly summary ({@code report_school_grade_summary}), never
 * the live tables, and answered with {@code dataAsOf} (the oldest refresh time of the rows used). Only the school
 * dashboard's "today" figures — attendance rate, classes missing attendance, score entry progress — are read live
 * from that one school's indexed rows and kept about a minute (PM 2026-12-10).
 *
 * <p>Scope: a school with {@code REPORT_VIEW_SCHOOL}; a district, province or the whole country with the matching
 * permission and the area inside the caller's scope (404 outside).
 */
// req: FR-RPT-001..005, API-RPT-01..05, API-RPT-07, BR-060, BR-061, S7-T07
@Service
public class ReportService {

    static final String SCHOOL = "REPORT_VIEW_SCHOOL";
    static final String DISTRICT = "REPORT_VIEW_DISTRICT";
    static final String PROVINCE = "REPORT_VIEW_PROVINCE";
    static final String NATIONAL = "REPORT_VIEW_NATIONAL";

    /** The 13 count columns, in {@link Totals} order. */
    private static final List<String> COUNTS = List.of("students_total", "students_female", "repeaters_total",
            "repeaters_female", "dropouts_total", "dropouts_female", "id_poor_total", "id_poor_female",
            "disability_total", "disability_female", "transferred_in", "transferred_out", "classes");

    /** Summed counts and the oldest refresh time (14 columns). */
    private static final String TOTALS = String.join(", ",
            COUNTS.stream().map(c -> "coalesce(sum(r." + c + "), 0)").toList()) + ", min(r.refreshed_at)";

    /** One row's counts and refresh time (14 columns). */
    private static final String ROW = String.join(", ", COUNTS.stream().map(c -> "r." + c).toList())
            + ", r.refreshed_at";

    /**
     * 집계.
     * Counts (students are counted once: transferred-out students only at the receiving school, BR-061).
     *
     * @param studentsTotal    students
     * @param studentsFemale   of them female
     * @param repeatersTotal   repeaters
     * @param repeatersFemale  of them female
     * @param dropoutsTotal    dropouts
     * @param dropoutsFemale   of them female
     * @param idPoorTotal      ID Poor
     * @param idPoorFemale     of them female
     * @param disabilityTotal  with a disability
     * @param disabilityFemale of them female
     * @param transferredIn    joined through a transfer
     * @param transferredOut   left through a transfer
     * @param classes          classes
     */
    public record Totals(int studentsTotal, int studentsFemale, int repeatersTotal, int repeatersFemale,
            int dropoutsTotal, int dropoutsFemale, int idPoorTotal, int idPoorFemale, int disabilityTotal,
            int disabilityFemale, int transferredIn, int transferredOut, int classes) {
    }

    /**
     * 학년 한 줄.
     * One grade.
     *
     * @param gradeId grade
     * @param totals  counts
     */
    public record GradeRow(int gradeId, Totals totals) {
    }

    /**
     * 오늘 출석 (실시간).
     * Today's attendance, live.
     *
     * @param date           today (Cambodia)
     * @param schoolDay      a day with classes
     * @param attendanceRate present share of the students of classes that took attendance, in percent (1 decimal)
     * @param absent         absent students
     * @param late           late students
     * @param classesTaken   classes that took attendance
     * @param classesMissing classes that did not
     */
    public record Today(String date, boolean schoolDay, String attendanceRate, int absent, int late,
            int classesTaken, List<MissingClass> classesMissing) {
    }

    /**
     * 출석을 안 한 학급.
     * A class without attendance today.
     *
     * @param classId   class
     * @param className name
     * @param gradeId   grade
     */
    public record MissingClass(String classId, String className, int gradeId) {
    }

    /**
     * 성적 입력 진행 (이번 달 시험).
     * Score entry progress of this month's test.
     *
     * @param periodId        period
     * @param periodNameKh    period name (Khmer)
     * @param periodNameEn    period name (English)
     * @param classes         classes
     * @param completeClasses classes with every score
     * @param locked          period locked
     */
    public record ScoreProgress(String periodId, String periodNameKh, String periodNameEn, int classes,
            int completeClasses, boolean locked) {
    }

    /**
     * 학교 대시보드.
     * The school dashboard.
     *
     * @param schoolId       school
     * @param academicYearId current year
     * @param dataAsOf       when the nightly figures were made ({@code null}: not yet)
     * @param totals         the whole school
     * @param grades         by grade
     * @param today          live figures
     * @param scores         score entry progress ({@code null}: no test this month)
     * @param todayAsOf      when the live figures were read
     */
    public record SchoolDashboard(String schoolId, String academicYearId, String dataAsOf, Totals totals,
            List<GradeRow> grades, Today today, ScoreProgress scores, String todayAsOf) {
    }

    /**
     * 지역 한 줄 (학교, 군, 도).
     * One area of a dashboard: a school, a district or a province.
     *
     * @param id     area
     * @param nameKh name (Khmer)
     * @param nameEn name (English)
     * @param totals counts
     */
    public record AreaRow(String id, String nameKh, String nameEn, Totals totals) {
    }

    /**
     * 지역 대시보드.
     * A district, province or national dashboard.
     *
     * @param level          DISTRICT, PROVINCE or NATIONAL
     * @param areaId         the district or province ({@code null}: national)
     * @param academicYearId year
     * @param dataAsOf       oldest refresh time of the rows used
     * @param totals         the whole area
     * @param rows           per school (district), per district (province), per province (national)
     */
    public record AreaDashboard(String level, String areaId, String academicYearId, String dataAsOf, Totals totals,
            List<AreaRow> rows) {
    }

    /**
     * 보고서의 학교 한 곳.
     * One school of the enrollment or dropout report.
     *
     * @param schoolId     school
     * @param schoolNameKh name (Khmer)
     * @param emisCode     EMIS code
     * @param districtId   district
     * @param grades       by grade
     * @param totals       the school
     * @param dataAsOf     refresh time
     */
    public record SchoolReport(String schoolId, String schoolNameKh, String emisCode, String districtId,
            List<GradeRow> grades, Totals totals, String dataAsOf) {
    }

    private record Area(String level, Long id) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AttendanceService attendance;
    private final ScoreService scores;
    private final JobQueue jobs;
    private final FastStore store;
    private final JsonMapper json;
    private final ReportProperties properties;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate writable;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param attendance   today's attendance
     * @param scores       score entry progress
     * @param jobs         job queue (refresh now)
     * @param store        cache of the live figures
     * @param json         JSON
     * @param properties   report settings
     * @param transactions transaction manager
     * @param clock        clock
     */
    public ReportService(JdbcClient jdbc, AccessGuard guard, AttendanceService attendance, ScoreService scores,
            JobQueue jobs,
            FastStore store, JsonMapper json, ReportProperties properties, PlatformTransactionManager transactions,
            Clock clock) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.attendance = attendance;
        this.scores = scores;
        this.jobs = jobs;
        this.store = store;
        this.json = json;
        this.properties = properties;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.writable = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ school

    /**
     * 학교 대시보드.
     * The school dashboard: students by grade and gender from the nightly summary, and today's live figures.
     *
     * @param schoolId school
     * @return the dashboard
     */
    // req: API-RPT-01, FR-RPT-001, PM 2026-12-10 (today live)
    public SchoolDashboard school(long schoolId) {
        Object[] nightly = readOnly.execute(s -> {
            guard.requireSchool(SCHOOL, schoolId);
            Long year = currentYear();
            if (year == null) {
                return new Object[] {null, null, List.<GradeRow>of(), empty()};
            }
            List<Object[]> rows = jdbc.sql("select r.grade_id, " + TOTALS + """
                             from report_school_grade_summary r
                            where r.school_id = ? and r.academic_year_id = ?
                            group by r.grade_id
                            order by r.grade_id""")
                    .param(schoolId).param(year)
                    .query((rs, n) -> new Object[] {new GradeRow(rs.getInt(1), totals(rs, 2)), rs.getTimestamp(15)})
                    .list();
            List<GradeRow> grades = rows.stream().map(r -> (GradeRow) r[0]).toList();
            Timestamp asOf = rows.stream().map(r -> (Timestamp) r[1]).min(Timestamp::compareTo).orElse(null);
            return new Object[] {year, asOf, grades, sum(grades)};
        });
        Long year = (Long) nightly[0];
        @SuppressWarnings("unchecked")
        List<GradeRow> grades = (List<GradeRow>) nightly[2];
        Live live = live(schoolId, year);
        return new SchoolDashboard(String.valueOf(schoolId), year == null ? null : String.valueOf(year),
                instant((Timestamp) nightly[1]), (Totals) nightly[3], grades, live.today(), live.scores(),
                live.readAt());
    }

    /**
     * 오늘 수치 (약 1분 보관).
     * Today's figures (kept about a minute).
     *
     * @param today  attendance
     * @param scores score entry progress
     * @param readAt when read
     */
    public record Live(Today today, ScoreProgress scores, String readAt) {
    }

    private Live live(long schoolId, Long year) {
        LocalDate today = SchoolTime.today(clock);
        String key = "rpt:today:" + schoolId + ":" + today;
        Live cached = store.get(key).map(v -> json.readValue(v, Live.class)).orElse(null);
        if (cached != null) {
            return cached;
        }
        DailyStatus daily = attendance.daily(schoolId, today);
        int students = 0;
        int absent = 0;
        List<MissingClass> missing = new ArrayList<>();
        for (DailyClass c : daily.classes()) {
            if (c.taken()) {
                students += c.students();
                absent += c.absentPermission() + c.absentNoPermission();
            } else if (c.students() > 0) {
                missing.add(new MissingClass(c.classId(), c.className(), c.gradeId()));
            }
        }
        String rate = students == 0 ? null : BigDecimal.valueOf((students - absent) * 100L)
                .divide(BigDecimal.valueOf(students), 1, RoundingMode.HALF_UP).toPlainString();
        Today t = new Today(today.toString(), daily.schoolDay(), rate, daily.absent(), daily.late(), daily.taken(),
                missing);
        ScoreProgress progress = null;
        Object[] period = year == null ? null : readOnly.execute(s -> jdbc.sql("""
                        select id, name_kh, name_en from assessment_periods
                        where academic_year_id = ? and period_type = 'MONTHLY_TEST' and period_month = ?""")
                .param(year).param(today.getMonthValue())
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3)})
                .optional().orElse(null));
        if (period != null) {
            SchoolOverview overview = scores.schoolOverview(schoolId, (Long) period[0]);
            progress = new ScoreProgress(String.valueOf(period[0]), (String) period[1], (String) period[2],
                    overview.classes().size(), overview.completeClasses(), overview.locked());
        }
        Live live = new Live(t, progress, clock.instant().toString());
        store.put(key, json.writeValueAsString(live), properties.todayCacheTtl());
        return live;
    }

    // ------------------------------------------------------------------------------------------------ areas

    /**
     * 군 대시보드: 학교별.
     * The district dashboard, one row per school.
     *
     * @param districtId     district
     * @param academicYearId year ({@code null}: current)
     * @return the dashboard
     */
    // req: API-RPT-02, FR-RPT-002
    public AreaDashboard district(long districtId, Long academicYearId) {
        return area(new Area("DISTRICT", districtId), academicYearId, """
                select sc.id, sc.name_kh, sc.name_en, %s
                from report_school_grade_summary r join schools sc on sc.id = r.school_id
                where r.academic_year_id = ? and r.district_id = ?
                group by sc.id, sc.name_kh, sc.name_en
                order by sc.name_kh, sc.id""");
    }

    /**
     * 도 대시보드: 군별.
     * The province dashboard, one row per district.
     *
     * @param provinceId     province
     * @param academicYearId year ({@code null}: current)
     * @return the dashboard
     */
    // req: API-RPT-03, FR-RPT-003
    public AreaDashboard province(long provinceId, Long academicYearId) {
        return area(new Area("PROVINCE", provinceId), academicYearId, """
                select d.id, d.name_kh, d.name_en, %s
                from report_school_grade_summary r join districts d on d.id = r.district_id
                where r.academic_year_id = ? and r.province_id = ?
                group by d.id, d.name_kh, d.name_en
                order by d.name_kh, d.id""");
    }

    /**
     * 전국 대시보드: 도별.
     * The national dashboard, one row per province.
     *
     * @param academicYearId year ({@code null}: current)
     * @return the dashboard
     */
    // req: API-RPT-04, FR-RPT-004
    public AreaDashboard national(Long academicYearId) {
        return area(new Area("NATIONAL", null), academicYearId, """
                select p.id, p.name_kh, p.name_en, %s
                from report_school_grade_summary r join provinces p on p.id = r.province_id
                where r.academic_year_id = ?
                group by p.id, p.name_kh, p.name_en
                order by p.id""");
    }

    private AreaDashboard area(Area area, Long academicYearId, String sql) {
        return readOnly.execute(s -> {
            requireArea(area);
            Long year = academicYearId != null ? academicYearId : currentYear();
            if (year == null) {
                return new AreaDashboard(area.level(), id(area.id()), null, null, empty(), List.of());
            }
            var spec = jdbc.sql(sql.formatted(TOTALS)).param(year);
            if (area.id() != null) {
                spec = spec.param(area.id());
            }
            List<Object[]> rows = spec.query((rs, n) -> new Object[] {new AreaRow(String.valueOf(rs.getLong(1)),
                    rs.getString(2), rs.getString(3), totals(rs, 4)), rs.getTimestamp(17)}).list();
            List<AreaRow> areaRows = rows.stream().map(r -> (AreaRow) r[0]).toList();
            Timestamp asOf = rows.stream().map(r -> (Timestamp) r[1]).min(Timestamp::compareTo).orElse(null);
            return new AreaDashboard(area.level(), id(area.id()), String.valueOf(year), instant(asOf),
                    sum(areaRows.stream().map(r -> new GradeRow(0, r.totals())).toList()), areaRows);
        });
    }

    // ------------------------------------------------------------------------------------------------ reports

    /**
     * 학적 보고서: 학교·학년별 (학교 단위 커서).
     * The enrollment report (DB design §6): per school and grade, total / female, repeaters, dropouts, ID Poor,
     * disability — one page of schools at a time.
     *
     * @param scope          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param id             the school, district or province ({@code null} for NATIONAL)
     * @param academicYearId year ({@code null}: current)
     * @param cursor         after this school
     * @param limit          schools per page (≤ 200)
     * @return a page of schools
     */
    // req: API-RPT-05, BR-060, BR-061
    public PageResponse<SchoolReport> enrollment(String scope, Long id, Long academicYearId, String cursor,
            Integer limit) {
        return schools(scope, id, academicYearId, cursor, limit, false);
    }

    /**
     * 중도 탈락 보고서: 탈락이 있는 학교·학년.
     * The dropout report: where students left (schools and grades with dropouts), one page of schools at a time.
     *
     * @param scope          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param id             the area ({@code null} for NATIONAL)
     * @param academicYearId year ({@code null}: current)
     * @param cursor         after this school
     * @param limit          schools per page (≤ 200)
     * @return a page of schools
     */
    // req: API-RPT-07
    public PageResponse<SchoolReport> dropouts(String scope, Long id, Long academicYearId, String cursor,
            Integer limit) {
        return schools(scope, id, academicYearId, cursor, limit, true);
    }

    private PageResponse<SchoolReport> schools(String scope, Long id, Long academicYearId, String cursor,
            Integer limit, boolean dropoutsOnly) {
        int size = Cursor.limit(limit);
        long after = cursor == null ? 0 : Cursor.decode(cursor);
        Area area = areaOf(scope, id);
        return readOnly.execute(s -> {
            requireArea(area);
            Long year = academicYearId != null ? academicYearId : currentYear();
            if (year == null) {
                return Cursor.page(List.of(), size, r -> 0L);
            }
            return page(area, year, after, size, dropoutsOnly);
        });
    }

    /**
     * 내보낼 범위 (요청 시 사용자 권한으로 확인).
     * What an export covers, checked with the caller's rights when it is requested.
     *
     * @param level          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param areaId         the school, district or province ({@code null}: national)
     * @param academicYearId year
     * @param schools        schools in the report
     */
    public record ExportScope(String level, Long areaId, long academicYearId, int schools) {
    }

    /**
     * 내보내기 요청 확인: 범위·권한·학년도, 학교 수.
     * Checks an export request like the report itself (permission, area in scope, year) and counts its schools.
     *
     * @param scope          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param id             the area ({@code null} for NATIONAL)
     * @param academicYearId year ({@code null}: current)
     * @param dropoutsOnly   the dropout report (schools with dropouts only)
     * @return the checked scope
     */
    // req: API-RPT-06, FR-RPT-002, S7-T08
    public ExportScope exportScope(String scope, Long id, Long academicYearId, boolean dropoutsOnly) {
        Area area = areaOf(scope, id);
        return readOnly.execute(s -> {
            requireArea(area);
            Long year = academicYearId != null ? academicYearId : currentYear();
            if (year == null || jdbc.sql("select count(*) from academic_years where id = ?").param(year)
                    .query(Integer.class).single() == 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                        List.of(FieldViolation.of("academicYearId", FieldErrorCode.INVALID_VALUE)), Map.of());
            }
            var count = jdbc.sql("select count(distinct r.school_id) from report_school_grade_summary r where "
                    + "r.academic_year_id = ? and " + filter(area) + (dropoutsOnly ? " and r.dropouts_total > 0" : ""))
                    .param(year);
            if (area.id() != null) {
                count = count.param(area.id());
            }
            return new ExportScope(area.level(), area.id(), year, count.query(Integer.class).single());
        });
    }

    /**
     * 내보내기 작업용 한 페이지 (권한 확인 없음: 요청 때 {@link #exportScope} 로 확인).
     * One page of schools for an export job. No rights check here: the job runs with system scope and the request
     * was checked by {@link #exportScope}.
     *
     * @param scope        the checked scope
     * @param after        after this school ID (0: from the start)
     * @param size         schools per page
     * @param dropoutsOnly the dropout report
     * @return a page of schools
     */
    // req: API-RPT-06, S7-T08
    public PageResponse<SchoolReport> exportPage(ExportScope scope, long after, int size, boolean dropoutsOnly) {
        return readOnly.execute(s -> page(new Area(scope.level(), scope.areaId()), scope.academicYearId(), after,
                size, dropoutsOnly));
    }

    /**
     * 내보내기 범위의 가장 오래된 갱신 시각.
     * The oldest refresh time of the rows an export uses, read once, so the Excel file can be written page by page
     * with "data as of" in its title lines (CX-3-02). No rights check: see {@link #exportPage}.
     *
     * @param scope        the checked scope
     * @param dropoutsOnly the dropout report
     * @return ISO instant, or {@code null} when there are no rows
     */
    // req: API-RPT-06, CX-3-02 (release review)
    public String exportDataAsOf(ExportScope scope, boolean dropoutsOnly) {
        Area area = new Area(scope.level(), scope.areaId());
        return readOnly.execute(s -> {
            var sql = jdbc.sql("select min(r.refreshed_at) from report_school_grade_summary r where "
                    + "r.academic_year_id = ? and " + filter(area) + (dropoutsOnly ? " and r.dropouts_total > 0" : ""))
                    .param(scope.academicYearId());
            if (area.id() != null) {
                sql = sql.param(area.id());
            }
            // min() over no rows is one row holding null
            List<Timestamp> oldest = sql.query((rs, n) -> rs.getTimestamp(1)).list();
            return oldest.isEmpty() ? null : instant(oldest.get(0));
        });
    }

    private static String filter(Area area) {
        return switch (area.level()) {
            case "SCHOOL" -> "r.school_id = ?";
            case "DISTRICT" -> "r.district_id = ?";
            case "PROVINCE" -> "r.province_id = ?";
            default -> "1 = 1";
        };
    }

    /** One page of schools (keyset on the school) with their grades; runs in the caller's transaction. */
    private PageResponse<SchoolReport> page(Area area, long year, long after, int size, boolean dropoutsOnly) {
        String filter = filter(area);
        {
            // one page of schools first (keyset on the school), then their grades
            var page = jdbc.sql("select distinct r.school_id from report_school_grade_summary r where "
                    + "r.academic_year_id = ? and " + filter + (dropoutsOnly ? " and r.dropouts_total > 0" : "")
                    + " and r.school_id > ? order by r.school_id limit ?").param(year);
            if (area.id() != null) {
                page = page.param(area.id());
            }
            List<Long> ids = page.param(after).param(size + 1).query(Long.class).list();
            if (ids.isEmpty()) {
                return Cursor.page(List.<SchoolReport>of(), size, r -> 0L);
            }
            List<Long> slice = ids.size() > size ? ids.subList(0, size) : ids;
            long last = slice.get(slice.size() - 1);
            Map<Long, SchoolReport> bySchool = new LinkedHashMap<>();
            Map<Long, List<GradeRow>> grades = new LinkedHashMap<>();
            Map<Long, Timestamp> asOf = new LinkedHashMap<>();
            Map<Long, String[]> names = new LinkedHashMap<>();
            var rowsSql = jdbc.sql("select r.school_id, sc.name_kh, sc.emis_code, r.district_id, r.grade_id, " + ROW
                    + " from report_school_grade_summary r join schools sc on sc.id = r.school_id"
                    + " where r.academic_year_id = ? and " + filter + " and r.school_id > ? and r.school_id <= ?"
                    + (dropoutsOnly ? " and r.dropouts_total > 0" : "")
                    + " order by r.school_id, r.grade_id").param(year);
            if (area.id() != null) {
                rowsSql = rowsSql.param(area.id());
            }
            rowsSql.param(after).param(last).query((rs, n) -> {
                long school = rs.getLong(1);
                names.putIfAbsent(school, new String[] {rs.getString(2), rs.getString(3), String.valueOf(rs.getLong(4))});
                grades.computeIfAbsent(school, k -> new ArrayList<>()).add(new GradeRow(rs.getInt(5), totals(rs, 6)));
                Timestamp t = rs.getTimestamp(19);
                asOf.merge(school, t, (a, b) -> a.before(b) ? a : b);
                return school;
            }).list();
            for (Map.Entry<Long, List<GradeRow>> g : grades.entrySet()) {
                String[] n = names.get(g.getKey());
                bySchool.put(g.getKey(), new SchoolReport(String.valueOf(g.getKey()), n[0], n[1], n[2], g.getValue(),
                        sum(g.getValue()), instant(asOf.get(g.getKey()))));
            }
            boolean more = ids.size() > size;
            return new PageResponse<>(List.copyOf(bySchool.values()),
                    new PageResponse.Page(size, more ? Cursor.encode(last) : null, more));
        }
    }

    /**
     * 지금 갱신 (전국 SYSTEM_ADMIN).
     * Queues a refresh now (operators, after a fix; the nightly one runs on its own).
     *
     * @param academicYearId year ({@code null}: current)
     * @return the job ID
     */
    // req: FR-RPT-005 (operations)
    public String refreshNow(Long academicYearId) {
        return writable.execute(s -> {
            guard.requireNationwide("SYSTEM_ADMIN");
            if (academicYearId != null && jdbc.sql("select count(*) from academic_years where id = ?")
                    .param(academicYearId).query(Integer.class).single() == 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                        List.of(FieldViolation.of("academicYearId", FieldErrorCode.INVALID_VALUE)), Map.of());
            }
            return String.valueOf(jobs.enqueue(ReportRefreshJob.TYPE, null,
                    new ReportRefreshJob.Payload(academicYearId)));
        });
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static Area areaOf(String scope, Long id) {
        String level = scope == null ? "" : scope.strip().toUpperCase();
        boolean needsId = !"NATIONAL".equals(level);
        if (!List.of("SCHOOL", "DISTRICT", "PROVINCE", "NATIONAL").contains(level) || needsId == (id == null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of(needsId && id == null && !level.isEmpty() ? "id" : "scope",
                            FieldErrorCode.INVALID_VALUE)), Map.of());
        }
        return new Area(level, needsId ? id : null);
    }

    /** The area must be inside the scope of its permission (404 outside, like a school). */
    private void requireArea(Area area) {
        switch (area.level()) {
            case "SCHOOL" -> guard.requireSchool(SCHOOL, area.id());
            case "DISTRICT" -> {
                AccessScope scope = scopeOrForbidden(DISTRICT);
                Long province = jdbc.sql("select province_id from districts where id = ?").param(area.id())
                        .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
                if (!scope.all() && !scope.districtIds().contains(area.id())
                        && !scope.provinceIds().contains(province)) {
                    throw new ApiException(ErrorCode.NOT_FOUND);
                }
            }
            case "PROVINCE" -> {
                AccessScope scope = scopeOrForbidden(PROVINCE);
                if (jdbc.sql("select count(*) from provinces where id = ?").param(area.id()).query(Integer.class)
                        .single() == 0 || (!scope.all() && !scope.provinceIds().contains(area.id()))) {
                    throw new ApiException(ErrorCode.NOT_FOUND);
                }
            }
            default -> {
                if (!scopeOrForbidden(NATIONAL).all()) {
                    throw new ApiException(ErrorCode.FORBIDDEN);
                }
            }
        }
    }

    private AccessScope scopeOrForbidden(String permission) {
        guard.require(permission);
        return guard.scopeFor(permission);
    }

    private Long currentYear() {
        return jdbc.sql("select id from academic_years where is_current").query(Long.class).optional().orElse(null);
    }

    private static Totals totals(ResultSet rs, int first) throws SQLException {
        int[] v = new int[13];
        for (int i = 0; i < 13; i++) {
            v[i] = rs.getInt(first + i);
        }
        return new Totals(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12]);
    }

    private static Totals sum(List<GradeRow> rows) {
        int[] v = new int[13];
        for (GradeRow r : rows) {
            Totals t = r.totals();
            int[] x = {t.studentsTotal(), t.studentsFemale(), t.repeatersTotal(), t.repeatersFemale(),
                t.dropoutsTotal(), t.dropoutsFemale(), t.idPoorTotal(), t.idPoorFemale(), t.disabilityTotal(),
                t.disabilityFemale(), t.transferredIn(), t.transferredOut(), t.classes()};
            for (int i = 0; i < 13; i++) {
                v[i] += x[i];
            }
        }
        return new Totals(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12]);
    }

    private static Totals empty() {
        return sum(List.of());
    }

    private static String id(Long id) {
        return id == null ? null : String.valueOf(id);
    }

    private static String instant(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }
}
