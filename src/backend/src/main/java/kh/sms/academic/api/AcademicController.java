package kh.sms.academic.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import kh.sms.academic.application.CalendarService;
import kh.sms.academic.application.CalendarService.PeriodValues;
import kh.sms.academic.application.CalendarService.Year;
import kh.sms.academic.application.CalendarService.YearCalendar;
import kh.sms.academic.application.CurriculumService;
import kh.sms.academic.application.CurriculumService.CopyResult;
import kh.sms.academic.application.CurriculumService.Curriculum;
import kh.sms.academic.application.CurriculumService.CurriculumInput;
import kh.sms.academic.application.CurriculumService.MentionBand;
import kh.sms.academic.application.CurriculumService.MentionBands;
import kh.sms.academic.application.CurriculumService.Subject;
import kh.sms.scores.application.PeriodLockService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 학사 일정·교육과정 API.
 * Academic calendar and curriculum endpoints (API §9.8, §9.9).
 */
// req: API-CAL-01..05, API-CUR-01..06
@Tag(name = "07 Academic calendar and curriculum", description = "Years, semesters, assessment periods, subjects, curriculum, mention bands (API-CAL, API-CUR)")
@RestController
@RequestMapping("/api/v1")
public class AcademicController {

    /**
     * 학년도 생성 요청.
     * New academic year.
     *
     * @param name      e.g. 2025-2026
     * @param startDate first day
     * @param endDate   last day
     */
    public record YearRequest(@NotBlank @Pattern(regexp = "^\\d{4}-\\d{4}$") String name,
            @NotNull LocalDate startDate, @NotNull LocalDate endDate) {
    }

    /**
     * 학기 생성 요청.
     * New semester.
     *
     * @param number    1 or 2
     * @param startDate first day
     * @param endDate   last day
     */
    public record SemesterRequest(@NotNull @Min(1) @Max(2) Integer number, @NotNull LocalDate startDate,
            @NotNull LocalDate endDate) {
    }

    /**
     * 평가 기간 생성 요청.
     * New assessment period.
     *
     * @param semesterId semester
     * @param periodType MONTHLY_TEST or SEMESTER_EXAM
     * @param month      month of a monthly test
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param sortOrder  display order (default: last)
     */
    public record PeriodRequest(@NotNull Long semesterId, @NotBlank String periodType, Integer month,
            @NotBlank @Size(max = 100) String nameKh, @NotBlank @Size(max = 100) String nameEn, Integer sortOrder) {
    }

    /**
     * 과목 생성 요청.
     * New subject.
     *
     * @param code   code (letters, digits, _)
     * @param nameKh Khmer name
     * @param nameEn English name
     */
    public record SubjectRequest(@NotBlank @Pattern(regexp = "^[A-Za-z0-9_]{2,30}$") String code,
            @NotBlank @Size(max = 100) String nameKh, @NotBlank @Size(max = 100) String nameEn) {
    }

    /**
     * 과목 수정 요청.
     * Subject update.
     *
     * @param version  version the client saw
     * @param nameKh   Khmer name
     * @param nameEn   English name
     * @param isActive active flag
     */
    public record SubjectUpdateRequest(@NotNull Integer version, @Size(min = 1, max = 100) String nameKh,
            @Size(min = 1, max = 100) String nameEn, Boolean isActive) {
    }

    /**
     * 교육과정 1행.
     * One curriculum row.
     *
     * @param subjectId        subject
     * @param maxScore         maximum score
     * @param coefficient      weight
     * @param hoursPerWeek     hours per week
     * @param countedInAverage counted in the average
     * @param sortOrder        report order
     */
    public record CurriculumRow(@NotNull Long subjectId,
            @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("9999.99") BigDecimal maxScore,
            @DecimalMin(value = "0", inclusive = false) @DecimalMax("999.99") BigDecimal coefficient,
            @DecimalMin("0") @DecimalMax("999.9") BigDecimal hoursPerWeek, Boolean countedInAverage,
            Integer sortOrder) {
    }

    /**
     * 교육과정 교체 요청.
     * Curriculum replacement.
     *
     * @param items the subjects (empty list removes all)
     */
    public record CurriculumRequest(@NotNull List<@Valid CurriculumRow> items) {
    }

    /**
     * 복사 요청.
     * Copy request.
     *
     * @param fromYearId source year
     * @param toYearId   target year
     */
    public record CopyRequest(@NotNull Long fromYearId, @NotNull Long toYearId) {
    }

    /**
     * 평어 구간 1개.
     * One mention band.
     *
     * @param minPercent  lower bound (inclusive)
     * @param maxPercent  upper bound (next band's minimum, or 100)
     * @param mentionKh   Khmer mention
     * @param mentionEn   English mention
     * @param letterGrade letter grade
     * @param isPassing   passing mention
     */
    public record BandRow(@NotNull BigDecimal minPercent, @NotNull BigDecimal maxPercent,
            @NotBlank @Size(max = 50) String mentionKh, @NotBlank @Size(max = 50) String mentionEn,
            @NotBlank @Size(max = 2) String letterGrade, @NotNull Boolean isPassing) {
    }

    /**
     * 평어 구간 교체 요청.
     * Mention band replacement.
     *
     * @param items bands
     */
    public record BandsRequest(@NotNull List<@Valid BandRow> items) {
    }

    private final CalendarService calendar;
    private final PeriodLockService locks;
    private final CurriculumService curriculum;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param calendar   calendar service
     * @param locks      per-school period locks
     * @param curriculum curriculum service
     */
    public AcademicController(CalendarService calendar, CurriculumService curriculum, PeriodLockService locks) {
        this.calendar = calendar;
        this.locks = locks;
        this.curriculum = curriculum;
    }

    /**
     * 학년도 목록 ({@code current=true}: 현재 학년도만).
     * Academic years; {@code current=true} returns only the current one.
     *
     * @param current only the current year
     * @return years
     */
    // req: API-CAL-01
    @GetMapping("/academic-years")
    public CalendarService.Years years(@RequestParam(required = false) Boolean current) {
        CalendarService.Years all = calendar.years();
        if (Boolean.TRUE.equals(current)) {
            return new CalendarService.Years(all.items().stream().filter(Year::current).toList());
        }
        return all;
    }

    /**
     * 학년도 생성.
     * Creates a year.
     *
     * @param body request
     * @return 201 with the year
     */
    // req: API-CAL-02
    @PostMapping("/academic-years")
    public ResponseEntity<Year> createYear(@Valid @RequestBody YearRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(calendar.createYear(body.name(), body.startDate(), body.endDate()));
    }

    /**
     * 현재 학년도 지정.
     * Makes a year the current one.
     *
     * @param yearId year
     * @return the year
     */
    // req: API-CAL-03
    @PostMapping("/academic-years/{yearId}/set-current")
    public Year setCurrent(@PathVariable long yearId) {
        return calendar.setCurrent(yearId);
    }

    /**
     * 학기 목록.
     * Semesters of a year.
     *
     * @param yearId year
     * @return semesters
     */
    // req: API-CAL-04
    @GetMapping("/academic-years/{yearId}/semesters")
    public List<CalendarService.Semester> semesters(@PathVariable long yearId) {
        return calendar.calendar(yearId).semesters();
    }

    /**
     * 학기 생성.
     * Creates a semester.
     *
     * @param yearId year
     * @param body   request
     * @return 201 with the year's calendar
     */
    // req: API-CAL-04
    @PostMapping("/academic-years/{yearId}/semesters")
    public ResponseEntity<YearCalendar> createSemester(@PathVariable long yearId,
            @Valid @RequestBody SemesterRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(calendar.createSemester(yearId, body.number(), body.startDate(), body.endDate()));
    }

    /**
     * 평가 기간 목록.
     * Assessment periods of a year. With {@code schoolId}, {@code locked} is the lock of that school (AMB-002);
     * without it, no period is shown as locked (periods are national, locks are per school).
     *
     * @param yearId   year
     * @param schoolId school whose locks to show (optional; must be inside the caller's scope)
     * @return periods
     */
    // req: API-CAL-05, S4-T04
    @GetMapping("/academic-years/{yearId}/assessment-periods")
    public List<CalendarService.Period> periods(@PathVariable long yearId,
            @RequestParam(required = false) Long schoolId) {
        List<CalendarService.Period> all = calendar.calendar(yearId).periods();
        Set<String> locked = schoolId == null ? Set.of() : locks.lockedPeriods(schoolId, yearId);
        return all.stream().map(p -> new CalendarService.Period(p.id(), p.semesterId(), p.periodType(), p.month(),
                p.nameKh(), p.nameEn(), p.sortOrder(), locked.contains(p.id()))).toList();
    }

    /**
     * 평가 기간 생성.
     * Creates an assessment period.
     *
     * @param yearId year
     * @param body   request
     * @return 201 with the year's calendar
     */
    // req: API-CAL-05
    @PostMapping("/academic-years/{yearId}/assessment-periods")
    public ResponseEntity<YearCalendar> createPeriod(@PathVariable long yearId,
            @Valid @RequestBody PeriodRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(calendar.createPeriod(yearId, new PeriodValues(
                body.semesterId(), body.periodType(), body.month(), body.nameKh(), body.nameEn(), body.sortOrder())));
    }

    /**
     * 과목 목록.
     * Subjects.
     *
     * @return subjects
     */
    // req: API-CUR-01
    @GetMapping("/subjects")
    public CurriculumService.Subjects subjects() {
        return curriculum.subjects();
    }

    /**
     * 과목 생성.
     * Creates a subject.
     *
     * @param body request
     * @return 201 with the subject
     */
    // req: API-CUR-02
    @PostMapping("/subjects")
    public ResponseEntity<Subject> createSubject(@Valid @RequestBody SubjectRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(curriculum.createSubject(body.code(), body.nameKh(), body.nameEn()));
    }

    /**
     * 과목 수정.
     * Updates a subject.
     *
     * @param subjectId subject
     * @param body      request
     * @return the subject
     */
    // req: API-CUR-02
    @PatchMapping("/subjects/{subjectId}")
    public Subject updateSubject(@PathVariable long subjectId, @Valid @RequestBody SubjectUpdateRequest body) {
        return curriculum.updateSubject(subjectId, body.version(), body.nameKh(), body.nameEn(), body.isActive());
    }

    /**
     * 학년(계열) 교육과정.
     * Curriculum of a grade (and track).
     *
     * @param academicYearId year
     * @param gradeId        grade
     * @param trackId        track (grades 10–12)
     * @return the curriculum
     */
    // req: API-CUR-03
    @GetMapping("/curriculum-subjects")
    public Curriculum curriculum(@RequestParam long academicYearId, @RequestParam int gradeId,
            @RequestParam(required = false) Integer trackId) {
        return curriculum.curriculum(academicYearId, gradeId, trackId);
    }

    /**
     * 학년(계열) 교육과정 교체.
     * Replaces the curriculum of a grade (and track).
     *
     * @param academicYearId year
     * @param gradeId        grade
     * @param trackId        track
     * @param body           new rows
     * @return the curriculum
     */
    // req: API-CUR-04
    @PutMapping("/curriculum-subjects")
    public Curriculum replaceCurriculum(@RequestParam long academicYearId, @RequestParam int gradeId,
            @RequestParam(required = false) Integer trackId, @Valid @RequestBody CurriculumRequest body) {
        return curriculum.replaceCurriculum(academicYearId, gradeId, trackId, body.items().stream()
                .map(r -> new CurriculumInput(r.subjectId(), r.maxScore(), r.coefficient(), r.hoursPerWeek(),
                        r.countedInAverage(), r.sortOrder()))
                .toList());
    }

    /**
     * 학년도 규칙 복사.
     * Copies a year's rules to another year.
     *
     * @param body request
     * @return counts
     */
    // req: API-CUR-05
    @PostMapping("/curriculum-subjects/copy")
    public CopyResult copy(@Valid @RequestBody CopyRequest body) {
        return curriculum.copy(body.fromYearId(), body.toYearId());
    }

    /**
     * 평어 구간.
     * Mention bands.
     *
     * @param academicYearId year
     * @param levelId        level
     * @return bands
     */
    // req: API-CUR-06
    @GetMapping("/mention-rules")
    public MentionBands mentionRules(@RequestParam long academicYearId, @RequestParam int levelId) {
        return curriculum.mentionRules(academicYearId, levelId);
    }

    /**
     * 평어 구간 교체.
     * Replaces the mention bands.
     *
     * @param academicYearId year
     * @param levelId        level
     * @param body           bands
     * @return bands
     */
    // req: API-CUR-06
    @PutMapping("/mention-rules")
    public MentionBands replaceMentionRules(@RequestParam long academicYearId, @RequestParam int levelId,
            @Valid @RequestBody BandsRequest body) {
        return curriculum.replaceMentionRules(academicYearId, levelId, body.items().stream()
                .map(b -> new MentionBand(b.minPercent(), b.maxPercent(), b.mentionKh(), b.mentionEn(),
                        b.letterGrade(), b.isPassing()))
                .toList());
    }
}
