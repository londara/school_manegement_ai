package kh.sms.scores.application;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.communication.application.ResultsReadyJob;
import kh.sms.scores.application.ResultService.ClassInfo;
import kh.sms.scores.application.ResultService.PeriodInfo;
import kh.sms.scores.application.ResultService.ResultType;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 성적 공개와 담임 의견.
 * Publishing a class's result to families, and the homeroom teacher's comment. A result is published only while it
 * is still right: calculated, every period it uses still locked, and no score sheet changed after the calculation.
 * Publishing again after a confirmed recalculation (the calculation withdraws the publication) counts up
 * {@code publish_count}. A comment is written only by the class's homeroom teacher and only until the result is
 * published. Both are audited.
 */
// req: FR-RES-002, FR-RES-005, BR-038, BR-040, API-RES-04, API-RES-07, S5-T04
@Service
public class PublicationService {

    /**
     * 공개 상태.
     * A class's publication.
     *
     * @param classId      class
     * @param resultType   type
     * @param periodId     period (PERIOD)
     * @param semesterId   semester (SEMESTER)
     * @param publishedAt  when published
     * @param publishCount 1 the first time, more after recalculations
     * @param students     students whose result is published
     */
    public record Publication(String classId, ResultType resultType, String periodId, String semesterId,
            String publishedAt, int publishCount, int students) {
    }

    /**
     * 저장된 담임 의견.
     * The saved comment.
     *
     * @param resultId       result
     * @param teacherComment comment or {@code null} when cleared
     */
    public record Comment(String resultId, String teacherComment) {
    }

    private record ResultRow(long yearId, long schoolId, long classId, String comment, boolean published) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final ResultService results;
    private final AuditService audit;
    private final ResultsReadyJob ready;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc    JDBC client
     * @param guard   access guard
     * @param results result service (class, periods, locks)
     * @param audit   audit log
     * @param ready   "results ready" messages (queued)
     */
    public PublicationService(JdbcClient jdbc, AccessGuard guard, ResultService results, AuditService audit,
            ResultsReadyJob ready) {
        this.ready = ready;
        this.jdbc = jdbc;
        this.guard = guard;
        this.results = results;
        this.audit = audit;
    }

    /**
     * 학급 성적 공개 (가족이 볼 수 있음).
     * Publishes a class's result: parents and students of the class can then see it. Publishing a result that is
     * already published changes nothing.
     *
     * @param classId    class
     * @param type       result type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the publication
     */
    // req: API-RES-04, FR-RES-002, BR-038
    @Transactional
    public Publication publish(long classId, ResultType type, Long periodId, Long semesterId) {
        ClassInfo cls = results.classInfo(classId);
        CurrentUser user = guard.require(ResultService.APPROVE);
        guard.requireSchool(ResultService.APPROVE, cls.schoolId());
        // MN-02: a queued calculation would later replace (and withdraw) what is published now, with no confirmation
        if (results.calculating(cls.schoolId())) {
            throw new ApiException(ErrorCode.CALCULATION_IN_PROGRESS);
        }
        List<PeriodInfo> periods = results.neededPeriods(cls.yearId(), type, periodId, semesterId);
        Long period = type == ResultType.PERIOD ? periodId : null;
        Long semester = type == ResultType.SEMESTER ? semesterId : null;
        // the scores behind the result can no longer change
        results.requireLocked(cls.schoolId(), periods);
        Timestamp calculatedAt = jdbc.sql("""
                        select min(calculated_at) from student_results
                        where academic_year_id = ? and class_id = ? and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?""")
                .param(cls.yearId()).param(cls.id()).param(type.name()).param(period).param(semester)
                .query(Timestamp.class).optional().orElse(null);
        if (calculatedAt == null || changedSince(cls, periods, calculatedAt)) {
            throw new ApiException(ErrorCode.RESULTS_NOT_CALCULATED);
        }
        Map<String, Object> before = jdbc.sql("""
                        select id, publish_count, withdrawn_at from result_publications
                        where class_id = ? and result_type = ? and assessment_period_id is not distinct from ?
                          and semester_id is not distinct from ?""")
                .param(cls.id()).param(type.name()).param(period).param(semester)
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong(1));
                    m.put("publishCount", rs.getInt(2));
                    m.put("withdrawn", rs.getTimestamp(3) != null);
                    return m;
                })
                .optional().orElse(null);
        if (before != null && !(Boolean) before.get("withdrawn")) {
            return state(cls, type, period, semester);   // already published
        }
        long id;
        if (before == null) {
            jdbc.sql("""
                            insert into result_publications (academic_year_id, school_id, class_id, result_type,
                                                             assessment_period_id, semester_id, published_by)
                            values (?, ?, ?, ?, ?, ?, ?)""")
                    .param(cls.yearId()).param(cls.schoolId()).param(cls.id()).param(type.name()).param(period)
                    .param(semester).param(user.userId()).update();
            id = jdbc.sql("""
                            select id from result_publications
                            where class_id = ? and result_type = ? and assessment_period_id is not distinct from ?
                              and semester_id is not distinct from ?""")
                    .param(cls.id()).param(type.name()).param(period).param(semester).query(Long.class).single();
        } else {
            id = (Long) before.get("id");
            jdbc.sql("""
                            update result_publications
                            set published_at = current_timestamp, published_by = ?, publish_count = publish_count + 1,
                                withdrawn_at = null
                            where id = ?""")
                    .param(user.userId()).param(id).update();
        }
        jdbc.sql("""
                        update student_results
                        set published_at = (select published_at from result_publications where id = ?)
                        where academic_year_id = ? and class_id = ? and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?""")
                .param(id).param(cls.yearId()).param(cls.id()).param(type.name()).param(period).param(semester)
                .update();
        Publication done = state(cls, type, period, semester);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("classId", cls.id());
        after.put("resultType", type.name());
        after.put("assessmentPeriodId", period);
        after.put("semesterId", semester);
        after.put("publishCount", done.publishCount());
        after.put("students", done.students());
        audit.record(AuditEntry.of(before == null ? "INSERT" : "UPDATE", "result_publications", id, cls.schoolId(),
                before, after));
        // FR-PAR-005: families hear about it from a job (in-app + Telegram); a republish says "corrected"
        ready.schedule(cls.schoolId(), id, done.publishCount());
        // the parents' home screens show it at once, not after their 60 s summary cache runs out
        results.forgetFamilySummaries(cls.id());
        return done;
    }

    /** A score sheet of the result's periods was saved after the calculation (unlocked, corrected, locked again). */
    private boolean changedSince(ClassInfo cls, List<PeriodInfo> periods, Timestamp calculatedAt) {
        // uq_score_sheets (year, class, period, subject)
        return jdbc.sql("""
                        select count(*) from score_sheets
                        where academic_year_id = :year and class_id = :class and assessment_period_id in (:periods)
                          and coalesce(updated_at, entered_at) > :calculated""")
                .param("year", cls.yearId()).param("class", cls.id())
                .param("periods", periods.stream().map(PeriodInfo::id).toList()).param("calculated", calculatedAt)
                .query(Long.class).single() > 0;
    }

    private Publication state(ClassInfo cls, ResultType type, Long period, Long semester) {
        return jdbc.sql("""
                        select p.published_at, p.publish_count,
                               (select count(*) from student_results r
                                where r.academic_year_id = p.academic_year_id and r.class_id = p.class_id
                                  and r.result_type = p.result_type
                                  and r.assessment_period_id is not distinct from p.assessment_period_id
                                  and r.semester_id is not distinct from p.semester_id)
                        from result_publications p
                        where p.class_id = ? and p.result_type = ? and p.assessment_period_id is not distinct from ?
                          and p.semester_id is not distinct from ?""")
                .param(cls.id()).param(type.name()).param(period).param(semester)
                .query((rs, n) -> new Publication(String.valueOf(cls.id()), type,
                        period == null ? null : String.valueOf(period), semester == null ? null : String.valueOf(semester),
                        rs.getTimestamp(1).toInstant().toString(), rs.getInt(2), rs.getInt(3)))
                .single();
    }

    /**
     * 담임 의견 저장 (공개 전까지).
     * Saves the homeroom teacher's comment on a student's result; blank clears it. Only until the result is
     * published ({@code COMMENT_LOCKED}).
     *
     * @param resultId result
     * @param text     comment, blank to clear
     * @return the saved comment
     */
    // req: API-RES-07, FR-RES-005, BR-040
    @Transactional
    public Comment comment(long resultId, String text) {
        CurrentUser user = CurrentUsers.require();
        // ix_student_results_id (V74); row-level security hides other schools' results (404)
        ResultRow row = jdbc.sql("""
                        select academic_year_id, school_id, class_id, teacher_comment, published_at is not null
                        from student_results where id = ?""")
                .param(resultId)
                .query((rs, n) -> new ResultRow(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4),
                        rs.getBoolean(5)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        guard.requireSchoolInScope(guard.scopeOfAnyRole(), row.schoolId());   // also without row-level security
        boolean homeroom = jdbc.sql("""
                        select count(*) from classes c join staff st on st.id = c.homeroom_staff_id
                        where c.id = ? and st.user_id = ?""")
                .param(row.classId()).param(user.userId()).query(Long.class).single() > 0;
        if (!homeroom) {
            throw new ApiException(ErrorCode.NOT_ASSIGNED_TO_CLASS);
        }
        String value = text == null || text.isBlank() ? null : text.strip();
        if (value != null && value.length() > 1000) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("teacherComment", FieldErrorCode.TOO_LONG)), Map.of());
        }
        // checked in the update too: publishing at the same moment wins
        int updated = jdbc.sql("""
                        update student_results set teacher_comment = ?
                        where academic_year_id = ? and id = ? and published_at is null""")
                .param(value).param(row.yearId()).param(resultId).update();
        if (row.published() || updated == 0) {
            throw new ApiException(ErrorCode.COMMENT_LOCKED);
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("teacherComment", row.comment());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("teacherComment", value);
        audit.record(AuditEntry.of("UPDATE", "student_results", resultId, row.schoolId(), before, after));
        return new Comment(String.valueOf(resultId), value);
    }
}
