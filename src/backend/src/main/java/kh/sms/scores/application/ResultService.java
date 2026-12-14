package kh.sms.scores.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.scores.domain.ResultCalculator;
import kh.sms.scores.domain.ResultCalculator.Band;
import kh.sms.scores.domain.ResultCalculator.Figures;
import kh.sms.scores.domain.ResultCalculator.IncompleteScoresException;
import kh.sms.scores.domain.ResultCalculator.Ranked;
import kh.sms.scores.domain.ResultCalculator.Settings;
import kh.sms.scores.domain.ResultCalculator.StudentMarks;
import kh.sms.scores.domain.ResultCalculator.SubjectRule;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 성적 계산 작업과 학급 석차표.
 * Result calculation and the class ranking list. Calculating runs as a background job for one class or a whole
 * school, one calculation per school at a time (a Redis key). Results come only from locked scores: a PERIOD needs
 * its period locked for the school, a SEMESTER or YEAR every period it uses. Each class is read in a short
 * transaction, calculated without one ({@link ResultCalculator}) and written in another short one that replaces
 * the class's previous results, so running the job again gives the same rows (ADR-007 #3, RA-3-02).
 */
// req: FR-RES-001, FR-RES-003, BR-035..037, API-RES-01..03, NFR-PERF-05, S4-T05
@Service
public class ResultService implements JobHandler {

    static final String TYPE = "RESULT_CALCULATION";
    static final String APPROVE = "SCORE_APPROVE";
    static final String VIEW = "RESULT_VIEW";
    /** Longest a school's calculation may hold its key if the worker dies. */
    static final Duration LOCK_TTL = Duration.ofMinutes(30);

    /**
     * 결과 종류 (시험 1개 / 학기 / 학년).
     * Result type.
     */
    public enum ResultType {
        /** One test. */
        PERIOD,
        /** A semester: monthly tests and the exam. */
        SEMESTER,
        /** The year: both semesters. */
        YEAR
    }

    /**
     * 계산 요청 (작업 payload).
     * What to calculate (also the job payload).
     *
     * @param classId    class, or {@code null} for every class of the school
     * @param resultType PERIOD, SEMESTER or YEAR
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @param yearId     year
     */
    public record Payload(Long classId, ResultType resultType, Long periodId, Long semesterId, long yearId) {
    }

    /**
     * 대기열에 넣은 작업.
     * The queued job.
     *
     * @param jobId job
     */
    public record Queued(String jobId) {
    }

    /**
     * 석차표의 학생 1명.
     * One student of the ranking list.
     *
     * @param rank         rank
     * @param classSize    students ranked
     * @param enrollmentId enrollment
     * @param studentId    student
     * @param studentCode  code
     * @param nameKh       Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param total        Σ(score × coefficient)
     * @param average      average (points)
     * @param percent      average as a percent of the maximum
     * @param mentionKh    mention (Khmer) or {@code null}
     * @param mentionEn    mention (English) or {@code null}
     * @param letterGrade  letter or {@code null}
     * @param passing      the mention is a pass ({@code null} without mention)
     * @param resultId     the stored result (the teacher comment's address, API-RES-07)
     * @param teacherComment homeroom teacher's comment or {@code null}
     */
    public record RankRow(int rank, int classSize, String enrollmentId, String studentId, String studentCode,
            String nameKh, String nameLatin, String gender, BigDecimal total, BigDecimal average, BigDecimal percent,
            String mentionKh, String mentionEn, String letterGrade, Boolean passing, String resultId,
            String teacherComment) {
    }

    /**
     * 학급 석차표.
     * Ranking list of a class.
     *
     * @param classId      class
     * @param className    name
     * @param resultType   type
     * @param periodId     period (PERIOD)
     * @param semesterId   semester (SEMESTER)
     * @param calculatedAt when calculated, {@code null} when not yet
     * @param publishedAt  when published, {@code null} when not published (or withdrawn by a new calculation)
     * @param rows         by rank, then name
     */
    public record RankingList(String classId, String className, ResultType resultType, String periodId,
            String semesterId, String calculatedAt, String publishedAt, List<RankRow> rows) {
    }

    record ClassInfo(long id, long schoolId, long yearId, int gradeId, Integer trackId, int levelId,
            String name) {
    }

    record PeriodInfo(long id, long semesterId, String type, LocalDate end, String nameKh, String nameEn) {
    }

    private record SemesterInfo(long id, int number, LocalDate start, LocalDate end) {
    }

    /**
     * One class's data for a calculation.
     *
     * @param rules          curriculum
     * @param subjectNames   subject → {Khmer, English}
     * @param bands          mention bands of the class's level
     * @param periods        the periods used, by ID
     * @param semesterIds    semester number → ID
     * @param activeByPeriod students in the class at the end of each period
     * @param marksByPeriod  scores of each period by enrollment
     * @param ranked         students to rank (in the class at the end of the last period used)
     */
    private record ClassData(List<SubjectRule> rules, Map<Long, String[]> subjectNames, List<Band> bands,
            Map<Long, PeriodInfo> periods, Map<Integer, Long> semesterIds, Map<Long, List<Long>> activeByPeriod,
            Map<Long, Map<Long, StudentMarks>> marksByPeriod, List<Long> ranked) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final JobQueue jobs;
    private final FastStore store;
    private final PeriodLockService locks;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate snapshot;
    private final AuditService audit;
    private final NotificationRepository outbox;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param jobs         job queue
     * @param store        Redis (one calculation per school)
     * @param locks        per-school period locks
     * @param transactions transaction manager (short transactions per class)
     * @param audit        audit log (confirmed recalculation of published results)
     * @param outbox       Telegram outbox (waiting "results ready" messages of withdrawn results are cancelled)
     */
    public ResultService(JdbcClient jdbc, AccessGuard guard, JobQueue jobs, FastStore store, PeriodLockService locks,
            PlatformTransactionManager transactions, AuditService audit, NotificationRepository outbox) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.jobs = jobs;
        this.store = store;
        this.locks = locks;
        this.audit = audit;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactions);
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        // MN-03: a class's lock check and its scores are read in one snapshot
        this.snapshot = new TransactionTemplate(transactions);
        this.snapshot.setReadOnly(true);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public String type() {
        return TYPE;
    }

    // ---------------------------------------------------------------------------------------------
    // Start (API-RES-01 / 02)
    // ---------------------------------------------------------------------------------------------

    /**
     * 학급 성적 계산 시작.
     * Starts the calculation for one class.
     *
     * @param classId    class
     * @param type       result type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @param confirmRepublish the director confirmed calculating a published result again (it is withdrawn)
     * @return the job
     */
    // req: API-RES-01, FR-RES-002
    @Transactional
    public Queued startClass(long classId, ResultType type, Long periodId, Long semesterId, boolean confirmRepublish) {
        ClassInfo cls = classInfo(classId);
        guard.require(APPROVE);
        guard.requireSchool(APPROVE, cls.schoolId());
        return start(cls.schoolId(), cls.yearId(), classId, type, periodId, semesterId, confirmRepublish);
    }

    /**
     * 학교 전체 성적 계산 시작.
     * Starts the calculation for every class of the school in the period's (or semester's) year.
     *
     * @param schoolId         school
     * @param type             result type
     * @param periodId         period (PERIOD)
     * @param semesterId       semester (SEMESTER)
     * @param yearId           year (YEAR)
     * @param confirmRepublish the director confirmed calculating published results again (they are withdrawn)
     * @return the job
     */
    // req: API-RES-02, FR-RES-002
    @Transactional
    public Queued startSchool(long schoolId, ResultType type, Long periodId, Long semesterId, Long yearId,
            boolean confirmRepublish) {
        guard.require(APPROVE);
        guard.requireSchool(APPROVE, schoolId);
        long year = switch (type) {
            case PERIOD -> yearOfPeriod(required(periodId, "assessmentPeriodId"));
            case SEMESTER -> yearOfSemester(required(semesterId, "semesterId"));
            case YEAR -> required(yearId, "academicYearId");
        };
        return start(schoolId, year, null, type, periodId, semesterId, confirmRepublish);
    }

    private Queued start(long schoolId, long yearId, Long classId, ResultType type, Long periodId, Long semesterId,
            boolean confirmRepublish) {
        List<PeriodInfo> needed = neededPeriods(yearId, type, periodId, semesterId);
        if (type == ResultType.YEAR) {
            requireEverySemester(yearId, needed);
        }
        requireLocked(schoolId, needed);
        if (needed.isEmpty() || type != ResultType.PERIOD && needed.stream()
                .noneMatch(p -> "SEMESTER_EXAM".equals(p.type()))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of(type == ResultType.SEMESTER ? "semesterId" : "academicYearId",
                            FieldErrorCode.INVALID_VALUE)), Map.of());
        }
        Long period = type == ResultType.PERIOD ? periodId : null;
        Long semester = type == ResultType.SEMESTER ? semesterId : null;
        // a published result changes only when the director confirms; the job then withdraws it (FR-RES-002)
        List<Long> published = publishedClasses(schoolId, yearId, classId, type, period, semester);
        if (!published.isEmpty()) {
            if (!confirmRepublish) {
                throw new ApiException(ErrorCode.RESULTS_ALREADY_PUBLISHED);
            }
            Map<String, Object> what = new LinkedHashMap<>();
            what.put("classIds", published);
            what.put("resultType", type.name());
            what.put("assessmentPeriodId", period);
            what.put("semesterId", semester);
            audit.record(new AuditEntry("UPDATE", "result_publications", null, schoolId, null, what,
                    "recalculate published results"));
        }
        // one calculation per school at a time (API-RES-02)
        String key = lockKey(schoolId);
        if (!store.putIfAbsent(key, "queued", LOCK_TTL)) {
            throw new ApiException(ErrorCode.CALCULATION_IN_PROGRESS);
        }
        // MN-01: if the enqueue or the commit fails, no job will ever release the key; drop it at once instead of
        // leaving the director with CALCULATION_IN_PROGRESS for LOCK_TTL
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        store.delete(key);
                    }
                }
            });
        }
        long jobId = jobs.enqueue(TYPE, schoolId, new Payload(classId, type, period, semester, yearId));
        store.put(key, String.valueOf(jobId), LOCK_TTL);
        return new Queued(String.valueOf(jobId));
    }

    /**
     * 결과에 쓰이는 시험 기간 (학년도 확인).
     * The periods a result uses; the period or semester must belong to the year.
     *
     * @param yearId     year
     * @param type       result type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the periods
     */
    List<PeriodInfo> neededPeriods(long yearId, ResultType type, Long periodId, Long semesterId) {
        return switch (type) {
            case PERIOD -> {
                PeriodInfo p = period(required(periodId, "assessmentPeriodId"));
                if (yearOfPeriod(p.id()) != yearId) {
                    throw new ApiException(ErrorCode.PERIOD_WRONG_YEAR);
                }
                yield List.of(p);
            }
            case SEMESTER -> {
                long s = required(semesterId, "semesterId");
                if (yearOfSemester(s) != yearId) {
                    throw new ApiException(ErrorCode.PERIOD_WRONG_YEAR);
                }
                yield periodsOfSemester(s);
            }
            case YEAR -> periodsOfYear(yearId);
        };
    }

    /**
     * 모든 기간이 학교에서 잠겼는지 확인.
     * Refuses unless every period is locked for the school.
     *
     * @param schoolId school
     * @param periods  periods
     */
    void requireLocked(long schoolId, List<PeriodInfo> periods) {
        boolean khmer = "km".equals(LocaleContextHolder.getLocale().getLanguage());
        for (PeriodInfo p : periods) {
            if (!locks.isLocked(schoolId, p.id())) {
                throw new ApiException(ErrorCode.PERIOD_NOT_LOCKED, Map.of("period", khmer ? p.nameKh() : p.nameEn()));
            }
        }
    }

    /**
     * 학년 결과는 모든 학기에 시험이 있어야 함 (RA-4-06).
     * A YEAR result needs at least one test in every semester of the year (all of them locked, checked next);
     * otherwise {@code YEAR_NOT_READY} with the semesters missing (a semester without tests would silently
     * count as the other one alone).
     *
     * @param yearId year
     * @param needed the year's periods
     */
    // req: RA-4-06, BR-038, S5-T08
    private void requireEverySemester(long yearId, List<PeriodInfo> needed) {
        boolean khmer = "km".equals(LocaleContextHolder.getLocale().getLanguage());
        List<String> missing = semesters(yearId).stream()
                .filter(s -> needed.stream().noneMatch(p -> p.semesterId() == s.id()))
                .sorted(java.util.Comparator.comparingInt(SemesterInfo::number))
                .map(s -> khmer ? KhmerDigits.toKhmer(String.valueOf(s.number())) : String.valueOf(s.number()))
                .toList();
        if (!missing.isEmpty()) {
            throw new ApiException(ErrorCode.YEAR_NOT_READY, Map.of("semesters", String.join(", ", missing)));
        }
    }

    /** Classes (one, or all of the school) whose result is published and not withdrawn. */
    private List<Long> publishedClasses(long schoolId, long yearId, Long classId, ResultType type, Long periodId,
            Long semesterId) {
        // ix_result_publications_school (school, year); the unique key for one class
        return jdbc.sql("""
                        select class_id from result_publications
                        where school_id = ? and academic_year_id = ? and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?
                          and withdrawn_at is null""")
                .param(schoolId).param(yearId).param(type.name()).param(periodId).param(semesterId)
                .query(Long.class).list().stream().filter(id -> classId == null || id.equals(classId)).toList();
    }

    // ---------------------------------------------------------------------------------------------
    // Job
    // ---------------------------------------------------------------------------------------------

    @Override
    public JobResult run(JobContext context) {
        Map<String, Object> done = context.recordedResult();
        if (done != null) {
            release(context);
            return JobResult.of(done);
        }
        // MN-01: the key is released only on a final outcome; while the worker waits to retry, no second
        // calculation of the school may start and race this one on student_results
        Map<String, Object> summary;
        try {
            summary = calculate(context);
        } catch (JobFailure failed) {
            release(context);
            throw failed;
        } catch (ApiException e) {
            // JobWorker retries only "busy"; any other business error ends the job
            if (e.code() != ErrorCode.SERVICE_UNAVAILABLE || context.isLastAttempt()) {
                release(context);
            }
            throw e;
        } catch (RuntimeException e) {
            if (context.isLastAttempt()) {
                release(context);
            }
            throw e;
        }
        release(context);
        return JobResult.of(summary);
    }

    private Map<String, Object> calculate(JobContext context) {
        Payload p = context.payload(Payload.class);
        long schoolId = context.schoolId();
        Locale locale = localeOf(context.requestedBy());
        ResultCalculator calc = new ResultCalculator(readOnly.execute(s -> settings()));
        List<Long> classIds = p.classId() != null ? List.of(p.classId())
                : readOnly.execute(s -> jdbc.sql("""
                                select id from classes where school_id = ? and academic_year_id = ? order by grade_id, name""")
                        .param(schoolId).param(p.yearId()).query(Long.class).list());
        List<PeriodInfo> needed = readOnly.execute(s -> neededPeriods(p.yearId(), p.resultType(), p.periodId(),
                p.semesterId()));
        int calculated = 0;
        int students = 0;
        List<String> incomplete = new ArrayList<>();
        List<String> unlocked = new ArrayList<>();
        for (int i = 0; i < classIds.size(); i++) {
            long classId = classIds.get(i);
            ClassInfo cls = readOnly.execute(s -> classInfo(classId));
            // MN-03: a period unlocked meanwhile is seen here (the class is skipped), and calculated_at is the time
            // of this snapshot, so a score saved after it always counts as changed since the calculation
            Snapshot snap = snapshot.execute(s -> {
                Optional<PeriodInfo> open = needed.stream().filter(n -> !locks.isLocked(schoolId, n.id())).findFirst();
                if (open.isPresent()) {
                    return new Snapshot(null, null, open.get());
                }
                Timestamp at = jdbc.sql("select current_timestamp").query(Timestamp.class).single();
                return new Snapshot(load(cls, p), at, null);
            });
            if (snap.unlocked() != null) {
                String period = "km".equals(locale.getLanguage()) ? snap.unlocked().nameKh() : snap.unlocked().nameEn();
                if (p.classId() != null) {
                    throw new JobFailure(ErrorCode.PERIOD_NOT_LOCKED, Map.of("period", period), null, null);
                }
                unlocked.add(cls.name() + ": " + period);
                continue;
            }
            ClassData data = snap.data();
            List<Ranked> ranked;
            try {
                ranked = calc.rank(figures(calc, data, p), data.bands());
            } catch (IncompleteScoresException e) {
                List<String> names = e.subjectIds().stream().map(id -> {
                    String[] n = data.subjectNames().get(id);
                    return n == null ? String.valueOf(id) : "km".equals(locale.getLanguage()) ? n[0] : n[1];
                }).toList();
                if (p.classId() != null) {
                    throw new JobFailure(ErrorCode.SCORES_INCOMPLETE,
                            Map.of("count", names.size(), "subjects", String.join(", ", names)), null, null);
                }
                incomplete.add(cls.name() + ": " + String.join(", ", names));
                continue;
            }
            transaction.execute(s -> {
                write(cls, p, ranked, snap.readAt());
                return null;
            });
            calculated++;
            students += ranked.size();
            context.progress(5 + 90 * (i + 1) / classIds.size(), "CLASS " + (i + 1) + "/" + classIds.size());
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("classes", classIds.size());
        summary.put("calculated", calculated);
        summary.put("students", students);
        summary.put("incomplete", incomplete);
        summary.put("unlocked", unlocked);
        transaction.execute(s -> {
            context.recordResult(summary);
            return null;
        });
        return summary;
    }

    /** Figures of the students to rank, by result type. */
    private static List<Figures> figures(ResultCalculator calc, ClassData data, Payload p) {
        Map<Long, Map<Long, Figures>> byPeriod = new HashMap<>();
        for (Map.Entry<Long, Map<Long, StudentMarks>> e : data.marksByPeriod().entrySet()) {
            List<StudentMarks> marks = data.activeByPeriod().get(e.getKey()).stream()
                    .map(id -> e.getValue().getOrDefault(id, new StudentMarks(id, Map.of(), Set.of()))).toList();
            Map<Long, Figures> f = new HashMap<>();
            for (Figures x : calc.period(data.rules(), marks)) {
                f.put(x.enrollmentId(), x);
            }
            byPeriod.put(e.getKey(), f);
        }
        List<Figures> out = new ArrayList<>();
        if (p.resultType() == ResultType.PERIOD) {
            Map<Long, Figures> f = byPeriod.get(p.periodId());
            data.ranked().forEach(id -> out.add(f.get(id)));
            return out;
        }
        for (long id : data.ranked()) {
            Figures r = p.resultType() == ResultType.SEMESTER
                    ? semester(calc, byPeriod, data, p.semesterId(), id)
                    : calc.year(id, semester(calc, byPeriod, data, semesterId(data, 1), id),
                            semester(calc, byPeriod, data, semesterId(data, 2), id));
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    private static Figures semester(ResultCalculator calc, Map<Long, Map<Long, Figures>> byPeriod, ClassData data,
            Long semesterId, long enrollment) {
        if (semesterId == null) {
            return null;
        }
        List<Figures> monthly = new ArrayList<>();
        Figures exam = null;
        for (PeriodInfo period : data.periods().values()) {
            if (period.semesterId() != semesterId) {
                continue;
            }
            Figures f = byPeriod.get(period.id()).get(enrollment);
            if (f == null) {
                continue;   // not in the class at that test
            }
            if ("SEMESTER_EXAM".equals(period.type())) {
                exam = f;
            } else {
                monthly.add(f);
            }
        }
        return calc.semester(enrollment, monthly, exam);
    }

    private static Long semesterId(ClassData data, int number) {
        return data.semesterIds().get(number);
    }

    /** Everything one class needs, read in one short transaction. */
    private ClassData load(ClassInfo cls, Payload p) {
        Map<Long, String[]> names = new HashMap<>();
        List<SubjectRule> rules = jdbc.sql("""
                        select cs.subject_id, cs.max_score, cs.coefficient, cs.is_counted_in_average, s.name_kh, s.name_en
                        from curriculum_subjects cs join subjects s on s.id = cs.subject_id
                        where cs.academic_year_id = ? and cs.grade_id = ? and cs.track_id is not distinct from ?""")
                .param(cls.yearId()).param(cls.gradeId()).param(cls.trackId())
                .query((rs, n) -> {
                    names.put(rs.getLong(1), new String[] {rs.getString(5), rs.getString(6)});
                    return new SubjectRule(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBoolean(4));
                })
                .list();
        List<Band> bands = jdbc.sql("""
                        select id, min_percent, max_percent from mention_rules where academic_year_id = ? and level_id = ?""")
                .param(cls.yearId()).param(cls.levelId())
                .query((rs, n) -> new Band(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3)))
                .list();
        List<PeriodInfo> periods = switch (p.resultType()) {
            case PERIOD -> List.of(period(p.periodId()));
            case SEMESTER -> periodsOfSemester(p.semesterId());
            case YEAR -> periodsOfYear(p.yearId());
        };
        Map<Long, PeriodInfo> periodById = new LinkedHashMap<>();
        periods.forEach(pi -> periodById.put(pi.id(), pi));
        Map<Integer, Long> semesterIds = new HashMap<>();
        semesters(cls.yearId()).forEach(s -> semesterIds.put(s.number(), s.id()));
        Map<Long, List<Long>> activeByPeriod = new HashMap<>();
        Map<Long, Map<Long, StudentMarks>> marksByPeriod = new HashMap<>();
        for (PeriodInfo pi : periods) {
            activeByPeriod.put(pi.id(), activeAt(cls.id(), pi.end()));
            marksByPeriod.put(pi.id(), marks(cls, pi.id()));
        }
        LocalDate rankDay = switch (p.resultType()) {
            case PERIOD -> periods.getFirst().end();
            case SEMESTER, YEAR -> periods.stream().map(PeriodInfo::end).max(LocalDate::compareTo).orElseThrow();
        };
        return new ClassData(rules, names, bands, periodById, semesterIds, activeByPeriod, marksByPeriod,
                activeAt(cls.id(), rankDay));
    }

    private Map<Long, StudentMarks> marks(ClassInfo cls, long periodId) {
        Map<Long, Map<Long, BigDecimal>> scores = new HashMap<>();
        Map<Long, Set<Long>> absent = new HashMap<>();
        jdbc.sql("""
                        select enrollment_id, subject_id, score, is_absent from scores
                        where academic_year_id = ? and class_id = ? and assessment_period_id = ?""")
                .param(cls.yearId()).param(cls.id()).param(periodId)
                .query((rs, n) -> {
                    long e = rs.getLong(1);
                    if (rs.getBoolean(4)) {
                        absent.computeIfAbsent(e, k -> new HashSet<>()).add(rs.getLong(2));
                    } else {
                        scores.computeIfAbsent(e, k -> new HashMap<>()).put(rs.getLong(2), rs.getBigDecimal(3));
                    }
                    return 1;
                })
                .list();
        Map<Long, StudentMarks> out = new HashMap<>();
        Set<Long> all = new HashSet<>(scores.keySet());
        all.addAll(absent.keySet());
        for (long e : all) {
            out.put(e, new StudentMarks(e, scores.getOrDefault(e, Map.of()), absent.getOrDefault(e, Set.of())));
        }
        return out;
    }

    /** One class read in one snapshot: its data and the read time, or the period found unlocked. */
    private record Snapshot(ClassData data, Timestamp readAt, PeriodInfo unlocked) {
    }

    private void write(ClassInfo cls, Payload p, List<Ranked> ranked, Timestamp readAt) {
        Long periodId = p.resultType() == ResultType.PERIOD ? p.periodId() : null;
        Long semesterId = p.resultType() == ResultType.SEMESTER ? p.semesterId() : null;
        // S5-T13: lock this result's rows first. A report book PDF job locks its row before linking a stored file
        // (ReportBookPdfService), so a job either finishes before this transaction removes the links below, or waits
        // and then finds its result gone — a PDF with the old marks can never stay linked.
        jdbc.sql("""
                        select id from student_results
                        where academic_year_id = ? and class_id = ? and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?
                        for update""")
                .param(cls.yearId()).param(cls.id()).param(p.resultType().name()).param(periodId).param(semesterId)
                .query(Long.class).list();
        // the homeroom teacher's comments stay with the student (API-RES-07)
        Map<Long, String> comments = new HashMap<>();
        jdbc.sql("""
                        select enrollment_id, teacher_comment from student_results
                        where academic_year_id = ? and class_id = ? and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?
                          and teacher_comment is not null""")
                .param(cls.yearId()).param(cls.id()).param(p.resultType().name()).param(periodId).param(semesterId)
                .query((rs, n) -> comments.put(rs.getLong(1), rs.getString(2))).list();
        // a published result calculated again (confirmed at the start) is withdrawn until published again, and its
        // report book PDFs are removed: the retention job deletes the expired files (FR-RES-002)
        List<Long> withdrawn = jdbc.sql("""
                        select id from result_publications
                        where class_id = ? and result_type = ? and assessment_period_id is not distinct from ?
                          and semester_id is not distinct from ? and withdrawn_at is null""")
                .param(cls.id()).param(p.resultType().name()).param(periodId).param(semesterId).query(Long.class).list();
        if (!withdrawn.isEmpty()) {
            jdbc.sql("update result_publications set withdrawn_at = current_timestamp where id in (:ids) "
                    + "and withdrawn_at is null").param("ids", withdrawn).update();
            forgetFamilySummaries(cls.id());
            // "results ready" messages still waiting would point to a withdrawn book (code review M2)
            outbox.cancelRelatedAfterCommit("result_publications", withdrawn, "results withdrawn");
        }
        // uq_report_book_files starts with enrollment_id; ix_files_expires finds the files to delete
        jdbc.sql("""
                        update files set expires_at = current_timestamp
                        where id in (select b.file_id from report_book_files b join enrollments e on e.id = b.enrollment_id
                                     where e.class_id = ? and b.result_type = ?
                                       and b.assessment_period_id is not distinct from ?
                                       and b.semester_id is not distinct from ?)""")
                .param(cls.id()).param(p.resultType().name()).param(periodId).param(semesterId).update();
        jdbc.sql("""
                        delete from report_book_files
                        where enrollment_id in (select id from enrollments where class_id = ?) and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?""")
                .param(cls.id()).param(p.resultType().name()).param(periodId).param(semesterId).update();
        jdbc.sql("""
                        delete from student_results
                        where academic_year_id = ? and class_id = ? and result_type = ?
                          and assessment_period_id is not distinct from ? and semester_id is not distinct from ?""")
                .param(cls.yearId()).param(cls.id()).param(p.resultType().name()).param(periodId).param(semesterId)
                .update();
        for (Ranked r : ranked) {
            jdbc.sql("""
                            insert into student_results (academic_year_id, school_id, class_id, enrollment_id, result_type,
                                                         assessment_period_id, semester_id, total_score, average,
                                                         average_percent, class_rank, class_size, mention_rule_id,
                                                         teacher_comment, calculated_at)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .param(cls.yearId()).param(cls.schoolId()).param(cls.id()).param(r.enrollmentId())
                    .param(p.resultType().name()).param(periodId).param(semesterId).param(r.total()).param(r.average())
                    .param(r.percent()).param(r.rank()).param(r.classSize())
                    .param(r.mention() == null ? null : r.mention().id())
                    .param(comments.get(r.enrollmentId()))
                    .param(readAt)
                    .update();
        }
    }

    /**
     * 반의 가족 요약 캐시 삭제 (커밋 후).
     * Drops the family summaries (60 s cache, FamilyService) of the class's students after the transaction commits:
     * a withdrawn result must disappear from the parents' home screens at once (S5-T13 security review F2), and a
     * published one must appear at once (families are told "results ready" right away).
     *
     * @param classId class
     */
    // req: S5-T13 F2, FR-RES-003
    void forgetFamilySummaries(long classId) {
        List<Long> studentIds = jdbc.sql("select distinct student_id from enrollments where class_id = ?")
                .param(classId).query(Long.class).list();
        Runnable forget = () -> studentIds.forEach(id -> ReportBookService.familySummaryKeys(id).forEach(store::delete));
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            forget.run();
                        }
                    });
        } else {
            forget.run();
        }
    }

    private void release(JobContext context) {
        String key = lockKey(context.schoolId());
        if (store.get(key).map(v -> v.equals(String.valueOf(context.id())) || v.equals("queued")).orElse(false)) {
            store.delete(key);
        }
    }

    /**
     * 학교에서 성적 계산이 대기 중이거나 실행 중인지.
     * Whether a calculation is queued or running for the school (MN-02: publishing waits for it).
     *
     * @param schoolId school
     * @return {@code true} while one is queued or running
     */
    // req: MN-02 (release review), API-RES-02
    boolean calculating(long schoolId) {
        return store.get(lockKey(schoolId)).isPresent();
    }

    /**
     * 학교의 성적 계산 잠금 키.
     * The key that marks a calculation queued or running for the school (also read by publishing, MN-02).
     *
     * @param schoolId school
     * @return the key
     */
    static String lockKey(long schoolId) {
        return "results:calculating:" + schoolId;
    }

    // ---------------------------------------------------------------------------------------------
    // Ranking list (API-RES-03)
    // ---------------------------------------------------------------------------------------------

    /**
     * 학급 석차표 (석차·학생수·총점·평균·평어).
     * Ranking list of a class: rank / class size, total, average, percent and mention; one query.
     *
     * @param classId    class
     * @param type       result type
     * @param periodId   period (PERIOD)
     * @param semesterId semester (SEMESTER)
     * @return the list (empty rows when not calculated yet)
     */
    // req: API-RES-03, FR-RES-003
    @Transactional(readOnly = true)
    public RankingList ranking(long classId, ResultType type, Long periodId, Long semesterId) {
        ClassInfo cls = classInfo(classId);
        CurrentUser user = CurrentUsers.require();
        guard.requireSchool(user.has(VIEW) ? VIEW : APPROVE, cls.schoolId());
        Long period = type == ResultType.PERIOD ? required(periodId, "assessmentPeriodId") : null;
        Long semester = type == ResultType.SEMESTER ? required(semesterId, "semesterId") : null;
        String[] calculatedAt = new String[1];
        List<RankRow> rows = jdbc.sql("""
                        select r.class_rank, r.class_size, r.enrollment_id, s.id, s.student_code, s.name_kh, s.name_latin,
                               s.gender, r.total_score, r.average, r.average_percent, m.mention_kh, m.mention_en,
                               m.letter_grade, m.is_passing, r.calculated_at, r.id, r.teacher_comment
                        from student_results r
                        join enrollments e on e.id = r.enrollment_id
                        join students s on s.id = e.student_id
                        left join mention_rules m on m.id = r.mention_rule_id
                        where r.academic_year_id = ? and r.class_id = ? and r.result_type = ?
                          and r.assessment_period_id is not distinct from ? and r.semester_id is not distinct from ?
                        order by r.class_rank, s.name_kh, s.id""")
                .param(cls.yearId()).param(cls.id()).param(type.name()).param(period).param(semester)
                .query((rs, n) -> {
                    calculatedAt[0] = rs.getTimestamp(16).toInstant().toString();
                    return new RankRow(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getString(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9),
                            rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getString(12), rs.getString(13),
                            rs.getString(14), (Boolean) rs.getObject(15, Boolean.class), rs.getString(17),
                            rs.getString(18));
                })
                .list();
        String publishedAt = jdbc.sql("""
                        select published_at from result_publications
                        where class_id = ? and result_type = ? and assessment_period_id is not distinct from ?
                          and semester_id is not distinct from ? and withdrawn_at is null""")
                .param(cls.id()).param(type.name()).param(period).param(semester)
                .query((rs, n) -> rs.getTimestamp(1).toInstant().toString()).optional().orElse(null);
        return new RankingList(String.valueOf(cls.id()), cls.name(), type, period == null ? null : String.valueOf(period),
                semester == null ? null : String.valueOf(semester), calculatedAt[0], publishedAt, rows);
    }

    // ------------------------------------------------------------------------------------------------

    private Settings settings() {
        Map<String, String> v = new HashMap<>();
        jdbc.sql("""
                        select setting_key, setting_value from system_settings where setting_key in
                        ('score_decimals', 'result_absent_counts_as_zero', 'result_rank_ties', 'result_semester_weights',
                         'result_year_weights')""")
                .query((rs, n) -> v.put(rs.getString(1), rs.getString(2))).list();
        return Settings.parse(v.get("score_decimals"), v.get("result_absent_counts_as_zero"), v.get("result_rank_ties"),
                v.get("result_semester_weights"), v.get("result_year_weights"));
    }

    private Locale localeOf(Long userId) {
        String language = userId == null ? "km"
                : readOnly.execute(s -> jdbc.sql("select preferred_language from users where id = ?").param(userId)
                        .query(String.class).optional().orElse("km").trim());
        return Locale.forLanguageTag(language);
    }

    ClassInfo classInfo(long classId) {
        return jdbc.sql("""
                        select c.id, c.school_id, c.academic_year_id, c.grade_id, c.track_id, g.level_id, c.name
                        from classes c join grades g on g.id = c.grade_id where c.id = ?""")
                .param(classId)
                .query((rs, n) -> new ClassInfo(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4),
                        (Integer) rs.getObject(5, Integer.class), rs.getInt(6), rs.getString(7)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private PeriodInfo period(long periodId) {
        return jdbc.sql("""
                        select p.id, p.semester_id, p.period_type, p.period_month, se.start_date, se.end_date, p.name_kh,
                               p.name_en
                        from assessment_periods p join semesters se on se.id = p.semester_id where p.id = ?""")
                .param(periodId)
                .query((rs, n) -> new PeriodInfo(rs.getLong(1), rs.getLong(2), rs.getString(3),
                        ScoreService.periodEnd(rs.getString(3), (Integer) rs.getObject(4, Integer.class),
                                rs.getDate(5).toLocalDate(), rs.getDate(6).toLocalDate()),
                        rs.getString(7), rs.getString(8)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private List<PeriodInfo> periodsOfSemester(long semesterId) {
        return jdbc.sql("select id from assessment_periods where semester_id = ? order by sort_order, id")
                .param(semesterId).query(Long.class).list().stream().map(this::period).toList();
    }

    private List<PeriodInfo> periodsOfYear(long yearId) {
        return jdbc.sql("select id from assessment_periods where academic_year_id = ? order by sort_order, id")
                .param(yearId).query(Long.class).list().stream().map(this::period).toList();
    }

    private List<SemesterInfo> semesters(long yearId) {
        return jdbc.sql("select id, number, start_date, end_date from semesters where academic_year_id = ?")
                .param(yearId)
                .query((rs, n) -> new SemesterInfo(rs.getLong(1), rs.getInt(2), rs.getDate(3).toLocalDate(),
                        rs.getDate(4).toLocalDate()))
                .list();
    }

    private long yearOfPeriod(long periodId) {
        return jdbc.sql("select academic_year_id from assessment_periods where id = ?").param(periodId)
                .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    private long yearOfSemester(long semesterId) {
        return jdbc.sql("select academic_year_id from semesters where id = ?").param(semesterId)
                .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** Students active in the class on the day: enrolled by then and not left before it. */
    private List<Long> activeAt(long classId, LocalDate day) {
        return jdbc.sql("""
                        select id from enrollments
                        where class_id = ? and enrolled_on <= ? and (left_on is null or left_on >= ?) order by id""")
                .param(classId).param(day).param(day).query(Long.class).list();
    }

    private static long required(Long value, String field) {
        if (value == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of(field, FieldErrorCode.REQUIRED)), Map.of());
        }
        return value;
    }
}
