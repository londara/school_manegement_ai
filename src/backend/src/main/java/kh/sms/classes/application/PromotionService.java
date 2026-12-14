package kh.sms.classes.application;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.classes.application.ClassService.ClassKey;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 학년말 진급 (미리보기 → 작업).
 * Year-end promotion (API-CLS-09): a preview per class with the suggested result from the YEAR result (PROMOTED
 * at or above {@code promotion_pass_percent} of the maximum, REPEAT below; at the last grade of a school level
 * GRADUATED instead of PROMOTED), staff change any student, then a job records each enrollment's result and
 * creates the next year's enrollments: promoted → the chosen class of the next grade, repeat → the chosen class of
 * the same grade ({@code is_repeater}), graduated → none. The old enrollment is kept as COMPLETED: past years are
 * never overwritten, each year is a new enrollment (BR-006, BR-007). A student already decided keeps that result;
 * running the job again changes nothing.
 */
// req: FR-CLS-005, BR-006, BR-007, API-CLS-09, S5-T08
@Service
public class PromotionService implements JobHandler {

    /** Job type. */
    public static final String TYPE = "PROMOTION";

    /**
     * 재적의 학년 결과 (진급 / 유급 / 졸업).
     * Year result of an enrollment.
     */
    public enum YearResult {
        /** To the next grade. */
        PROMOTED,
        /** The same grade again. */
        REPEAT,
        /** Leaves the school level (last grade). */
        GRADUATED
    }

    /**
     * 학생별 변경.
     * A staff decision for one student.
     *
     * @param enrollmentId enrollment
     * @param yearResult   result
     */
    public record Change(@NotNull Long enrollmentId, @NotNull YearResult yearResult) {
    }

    /**
     * 학급별 계획.
     * The plan of one class.
     *
     * @param classId           class of the year
     * @param promotedToClassId next year's class of the next grade (needed when someone is promoted)
     * @param repeatToClassId   next year's class of the same grade (needed when someone repeats)
     * @param changes           staff decisions that replace the suggestion
     */
    public record ClassPlan(@NotNull Long classId, Long promotedToClassId, Long repeatToClassId,
            List<@Valid Change> changes) {
    }

    /**
     * 진급 요청.
     * What to promote.
     *
     * @param academicYearId     the year that ends
     * @param nextAcademicYearId the year the new enrollments belong to
     * @param classes            classes
     */
    public record Request(@NotNull Long academicYearId, @NotNull Long nextAcademicYearId,
            @NotEmpty List<@Valid ClassPlan> classes) {
    }

    /**
     * 학생 1행.
     * One student in the preview.
     *
     * @param enrollmentId enrollment
     * @param studentId    student
     * @param studentCode  code
     * @param nameKh       name
     * @param average      YEAR average or {@code null}
     * @param percent      YEAR percent or {@code null}
     * @param suggested    from the YEAR result ({@code null} without one)
     * @param result       what will be recorded ({@code null}: missing)
     * @param done         already recorded (not changed again)
     */
    public record StudentLine(String enrollmentId, String studentId, String studentCode, String nameKh,
            BigDecimal average, BigDecimal percent, YearResult suggested, YearResult result, boolean done) {
    }

    /**
     * 학급 미리보기.
     * One class in the preview.
     *
     * @param classId           class
     * @param className         name
     * @param gradeId           grade
     * @param promotedToClassId target for promoted students
     * @param repeatToClassId   target for repeaters
     * @param promoted          promoted
     * @param repeat            repeating
     * @param graduated         graduating
     * @param missing           without a result
     * @param students          students by name
     */
    public record ClassPreview(String classId, String className, int gradeId, String promotedToClassId,
            String repeatToClassId, int promoted, int repeat, int graduated, int missing, List<StudentLine> students) {
    }

    /**
     * 미리보기.
     * The preview.
     *
     * @param academicYearId     year
     * @param nextAcademicYearId next year
     * @param passPercent        the setting used for the suggestion
     * @param missing            students without a result (must be 0 to confirm)
     * @param classes            classes
     */
    public record Preview(String academicYearId, String nextAcademicYearId, BigDecimal passPercent, int missing,
            List<ClassPreview> classes) {
    }

    /**
     * 작업 등록 결과.
     * The queued job.
     *
     * @param jobId job
     */
    public record Queued(String jobId) {
    }

    /**
     * 작업 내용.
     * Job payload.
     *
     * @param request the confirmed request
     */
    public record Payload(Request request) {
    }

    private record Year(long id, LocalDate start, LocalDate end, boolean current) {
    }

    private record Row(long enrollmentId, long studentId, String code, String nameKh, String status,
            String stored, BigDecimal average, BigDecimal percent, boolean nextEnrolled) {
    }

    private record Planned(ClassKey cls, String className, Long promotedTo, Long repeatTo, List<Row> rows,
            List<YearResult> results, ClassPreview preview) {
    }

    private record Plan(Year next, BigDecimal pass, int missing, List<Planned> classes) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final ClassService classes;
    private final JobQueue jobs;
    private final AuditService audit;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access checks
     * @param classes      classes (keys, cache)
     * @param jobs         job queue
     * @param audit        audit log
     * @param transactions transactions (one per class in the job)
     */
    public PromotionService(JdbcClient jdbc, AccessGuard guard, ClassService classes, JobQueue jobs,
            AuditService audit, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.classes = classes;
        this.jobs = jobs;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /**
     * 미리보기.
     * The preview: suggested and chosen result of every student, and the target classes checked.
     *
     * @param schoolId school
     * @param request  plan
     * @return the preview
     */
    // req: API-CLS-09 (dryRun), FR-CLS-005
    @Transactional(readOnly = true)
    public Preview preview(long schoolId, Request request) {
        guard.requireSchool(ClassService.CLASS_MANAGE, schoolId);
        return preview(request, plan(schoolId, request, false));
    }

    /**
     * 확정 → 작업 등록.
     * Confirms: checks the whole plan (no student without a result, target classes given) and queues the job.
     *
     * @param schoolId school
     * @param request  plan
     * @return the job
     */
    // req: API-CLS-09, FR-CLS-005, BR-007
    @Transactional
    public Queued confirm(long schoolId, Request request) {
        guard.requireSchool(ClassService.CLASS_MANAGE, schoolId);
        Plan plan = plan(schoolId, request, true);
        if (plan.missing() > 0) {
            throw new ApiException(ErrorCode.PROMOTION_INCOMPLETE, Map.of("count", plan.missing()));
        }
        return new Queued(String.valueOf(jobs.enqueue(TYPE, schoolId, new Payload(request))));
    }

    // ---------------------------------------------------------------------------------------------
    // Job
    // ---------------------------------------------------------------------------------------------

    @Override
    public JobResult run(JobContext context) {
        Map<String, Object> recorded = context.recordedResult();
        if (recorded != null) {
            return JobResult.of(recorded);
        }
        long schoolId = context.schoolId();
        Request request = context.payload(Payload.class).request();
        Plan plan = readOnly.execute(s -> plan(schoolId, request, true));
        if (plan.missing() > 0) {
            throw new JobFailure(ErrorCode.PROMOTION_INCOMPLETE, Map.of("count", plan.missing()), null, null);
        }
        int[] totals = new int[4];   // promoted, repeat, graduated, already done
        for (int i = 0; i < plan.classes().size(); i++) {
            Planned c = plan.classes().get(i);
            int[] counts = transaction.execute(s -> apply(schoolId, plan.next(), c, context.requestedBy()));
            for (int k = 0; k < totals.length; k++) {
                totals[k] += counts[k];
            }
            context.progress(5 + 90 * (i + 1) / plan.classes().size(), "CLASS " + (i + 1) + "/" + plan.classes().size());
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("classes", plan.classes().size());
        summary.put("promoted", totals[0]);
        summary.put("repeat", totals[1]);
        summary.put("graduated", totals[2]);
        summary.put("alreadyDone", totals[3]);
        transaction.execute(s -> {
            context.recordResult(summary);
            return null;
        });
        return JobResult.of(summary);
    }

    /** One class in one transaction: record the results, create next year's enrollments, audit. */
    private int[] apply(long schoolId, Year next, Planned c, Long userId) {
        int[] counts = new int[4];
        for (int i = 0; i < c.rows().size(); i++) {
            Row r = c.rows().get(i);
            YearResult result = c.results().get(i);
            // a decided student is never changed again (BR-006); the update re-checks it (concurrent runs)
            int changed = "COMPLETED".equals(r.status()) && r.stored() != null ? 0 : jdbc.sql("""
                            update enrollments set year_result = ?, year_result_by = ?, year_result_at = current_timestamp,
                                   status = 'COMPLETED', version = version + 1, updated_at = current_timestamp
                            where id = ? and status = 'ACTIVE'""")
                    .param(result.name()).param(userId).param(r.enrollmentId()).update();
            if (changed == 0) {
                counts[3]++;
                continue;
            }
            counts[result.ordinal()]++;
            if (result != YearResult.GRADUATED && !r.nextEnrolled()) {
                long target = result == YearResult.PROMOTED ? c.promotedTo() : c.repeatTo();
                jdbc.sql("""
                                insert into enrollments (student_id, class_id, school_id, enrolled_on, is_repeater)
                                values (?, ?, ?, ?, ?)""")
                        .param(r.studentId()).param(target).param(schoolId).param(next.start())
                        .param(result == YearResult.REPEAT).update();
            }
        }
        if (counts[0] + counts[1] + counts[2] > 0) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("classId", c.cls().id());
            data.put("nextAcademicYearId", next.id());
            data.put("promoted", counts[0]);
            data.put("repeat", counts[1]);
            data.put("graduated", counts[2]);
            data.put("promotedToClassId", c.promotedTo());
            data.put("repeatToClassId", c.repeatTo());
            data.put("decidedBy", userId);
            audit.record(AuditEntry.of("UPDATE", "enrollments", null, schoolId, null, data));
        }
        classes.evictAfterCommit(schoolId, c.cls().yearId());
        classes.evictAfterCommit(schoolId, next.id());
        return counts;
    }

    // ---------------------------------------------------------------------------------------------
    // Plan
    // ---------------------------------------------------------------------------------------------

    /** Reads and checks the plan; {@code strict} also needs the target class of every result used. */
    private Plan plan(long schoolId, Request request, boolean strict) {
        Year from = year(request.academicYearId()).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        Year next = year(request.nextAcademicYearId()).filter(y -> y.start().isAfter(from.end()))
                .orElseThrow(() -> new ApiException(ErrorCode.NEXT_YEAR_MISSING));
        // BR-006: only the year that is ending (still current, or just before the new current year)
        if (!from.current() && !next.current()) {
            throw new ApiException(ErrorCode.YEAR_CLOSED);
        }
        BigDecimal pass = passPercent();
        Set<Long> seen = new HashSet<>();
        List<Planned> planned = new ArrayList<>();
        int missing = 0;
        for (int i = 0; i < request.classes().size(); i++) {
            ClassPlan cp = request.classes().get(i);
            String at = "classes[" + i + "]";
            ClassKey cls = classKey(cp.classId(), at + ".classId");
            if (cls.schoolId() != schoolId || cls.yearId() != from.id() || !seen.add(cls.id())) {
                throw field(at + ".classId", FieldErrorCode.INVALID_VALUE);
            }
            if (cp.promotedToClassId() != null) {
                target(cp.promotedToClassId(), schoolId, next.id(), cls.gradeId() + 1, at + ".promotedToClassId");
            }
            if (cp.repeatToClassId() != null) {
                target(cp.repeatToClassId(), schoolId, next.id(), cls.gradeId(), at + ".repeatToClassId");
            }
            boolean lastGrade = lastGradeOfLevel(cls.gradeId());
            List<Row> rows = rows(cls.id(), from.id(), next.id());
            Map<Long, YearResult> changes = new HashMap<>();
            List<Change> given = cp.changes() == null ? List.of() : cp.changes();
            for (int k = 0; k < given.size(); k++) {
                Change ch = given.get(k);
                long id = ch.enrollmentId();
                if (rows.stream().noneMatch(r -> r.enrollmentId() == id)
                        || ch.yearResult() == YearResult.GRADUATED && !lastGrade
                        || ch.yearResult() == YearResult.PROMOTED && cls.gradeId() == 12) {
                    throw field(at + ".changes[" + k + "].yearResult", FieldErrorCode.INVALID_VALUE);
                }
                changes.put(id, ch.yearResult());
            }
            List<StudentLine> lines = new ArrayList<>();
            List<YearResult> results = new ArrayList<>();
            int[] counts = new int[4];
            for (Row r : rows) {
                boolean done = "COMPLETED".equals(r.status()) && r.stored() != null;
                YearResult suggested = r.percent() == null ? null : r.percent().compareTo(pass) >= 0
                        ? lastGrade ? YearResult.GRADUATED : YearResult.PROMOTED : YearResult.REPEAT;
                YearResult result = done ? YearResult.valueOf(r.stored())
                        : changes.getOrDefault(r.enrollmentId(), suggested);
                if (result == null) {
                    counts[3]++;
                } else {
                    counts[result.ordinal()]++;
                }
                results.add(result);
                lines.add(new StudentLine(String.valueOf(r.enrollmentId()), String.valueOf(r.studentId()), r.code(),
                        r.nameKh(), r.average(), r.percent(), suggested, result, done));
                if (strict && !done && result != null) {
                    if (result == YearResult.PROMOTED && cp.promotedToClassId() == null) {
                        throw field(at + ".promotedToClassId", FieldErrorCode.REQUIRED);
                    }
                    if (result == YearResult.REPEAT && cp.repeatToClassId() == null) {
                        throw field(at + ".repeatToClassId", FieldErrorCode.REQUIRED);
                    }
                }
            }
            missing += counts[3];
            ClassPreview preview = new ClassPreview(String.valueOf(cls.id()), className(cls.id()), cls.gradeId(),
                    str(cp.promotedToClassId()), str(cp.repeatToClassId()), counts[0], counts[1], counts[2], counts[3],
                    lines);
            planned.add(new Planned(cls, preview.className(), cp.promotedToClassId(), cp.repeatToClassId(), rows,
                    results, preview));
        }
        return new Plan(next, pass, missing, planned);
    }

    private static Preview preview(Request request, Plan plan) {
        return new Preview(String.valueOf(request.academicYearId()), String.valueOf(request.nextAcademicYearId()),
                plan.pass(), plan.missing(), plan.classes().stream().map(Planned::preview).toList());
    }

    /**
     * The class's students still in it (ACTIVE) or already decided (COMPLETED), with the YEAR result; transferred
     * and dropped-out students are not promoted. ix_enrollments_class_status; student_results by year partition.
     */
    private List<Row> rows(long classId, long yearId, long nextYearId) {
        return jdbc.sql("""
                        select e.id, e.student_id, s.student_code, s.name_kh, e.status, e.year_result,
                               r.average, r.average_percent,
                               exists (select 1 from enrollments n join classes nc on nc.id = n.class_id
                                       where n.student_id = e.student_id and nc.academic_year_id = ?)
                        from enrollments e
                        join students s on s.id = e.student_id
                        left join student_results r on r.academic_year_id = ? and r.enrollment_id = e.id
                                                   and r.result_type = 'YEAR'
                        where e.class_id = ? and e.status in ('ACTIVE', 'COMPLETED')
                        order by s.name_kh, e.id""")
                .param(nextYearId).param(yearId).param(classId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBoolean(9)))
                .list();
    }

    private java.util.Optional<Year> year(long yearId) {
        return jdbc.sql("select id, start_date, end_date, is_current from academic_years where id = ?").param(yearId)
                .query((rs, n) -> new Year(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getDate(3).toLocalDate(),
                        rs.getBoolean(4)))
                .optional();
    }

    private ClassKey classKey(long classId, String field) {
        try {
            return classes.key(classId);
        } catch (ApiException e) {
            throw field(field, FieldErrorCode.INVALID_VALUE);
        }
    }

    private void target(long classId, long schoolId, long yearId, int gradeId, String field) {
        ClassKey t = classKey(classId, field);
        if (t.schoolId() != schoolId || t.yearId() != yearId || t.gradeId() != gradeId) {
            throw field(field, FieldErrorCode.INVALID_VALUE);
        }
    }

    private boolean lastGradeOfLevel(int gradeId) {
        return jdbc.sql("select l.last_grade from grades g join education_levels l on l.id = g.level_id where g.id = ?")
                .param(gradeId).query(Integer.class).single() == gradeId;
    }

    private String className(long classId) {
        return jdbc.sql("select name from classes where id = ?").param(classId).query(String.class).single();
    }

    private BigDecimal passPercent() {
        return jdbc.sql("select setting_value from system_settings where setting_key = 'promotion_pass_percent'")
                .query(String.class).optional().map(v -> new BigDecimal(v.trim())).orElse(BigDecimal.valueOf(50));
    }

    private static String str(Long id) {
        return id == null ? null : String.valueOf(id);
    }

    private static ApiException field(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }
}
