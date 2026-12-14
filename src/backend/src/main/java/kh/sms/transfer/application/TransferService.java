package kh.sms.transfer.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.classes.application.ClassService;
import kh.sms.scores.application.ReportBookService;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.db.Like;
import kh.sms.shared.db.SystemReads;
import kh.sms.shared.db.SystemWrites;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.redis.FastStore;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 전학: 요청(보내는 학교), 수락·거절(받는 학교), 취소(보내는 학교).
 * Transfers between schools: the sending school requests, the receiving school accepts into one of its classes or
 * rejects with a reason, the sending school may cancel while it waits.
 *
 * <p>One student record for life: accepting never copies the student, it adds an enrollment at the new school to
 * the same record and moves the student's current school, so the history, the guardians and the family logins
 * follow (FR-TRF-002/003). Until it accepts, the receiving school sees only a summary (PM 2026-12-10): name, code,
 * gender, date of birth, grade, the sending school and a yearly history (year, grade, school, result) — no scores,
 * attendance, guardians or contact data.
 *
 * <p>Rights are checked in the user's own transaction (row-level security applies). Accepting and rejecting change
 * rows of both schools, which no single school's scope may write, so they run through {@link SystemWrites} after
 * that check, re-check the transfer under a row lock and are audited in the user's name (ADR-011).
 */
// req: FR-TRF-001..004, BR-010..014, API-TRF-01..04, ADR-011, S7-T04
@Service
public class TransferService {

    /** Permission to request, accept, reject and cancel transfers. */
    public static final String MANAGE = "TRANSFER_MANAGE";

    static final Set<String> REQUEST_TYPES = Set.of("LEVEL_CHANGE", "MID_YEAR", "BETWEEN_YEARS", "TO_OUTSIDE");
    static final Set<String> STATUSES = Set.of("REQUESTED", "ACCEPTED", "REJECTED", "CANCELLED");

    /**
     * 전학 요청.
     * A transfer request from the sending school.
     *
     * @param studentId        student (of the caller's school)
     * @param toSchoolId       receiving school; empty for {@code TO_OUTSIDE}
     * @param transferType     {@code LEVEL_CHANGE} (after grade 6 or 9), {@code MID_YEAR}, {@code BETWEEN_YEARS} or
     *                         {@code TO_OUTSIDE} (leaves the system: abroad, private school)
     * @param reason           reason (required)
     * @param transferLetterNo official transfer letter number (free text)
     * @param leftOn           last day at the sending school (default today)
     */
    public record NewTransfer(Long studentId, Long toSchoolId, String transferType, String reason,
            String transferLetterNo, LocalDate leftOn) {
    }

    /**
     * 수락: 받는 학교의 학급.
     * Accepting: the receiving school's class.
     *
     * @param classId    class of the receiving school
     * @param enrolledOn first day (default today)
     * @param repeater   repeating the grade
     */
    public record Acceptance(Long classId, LocalDate enrolledOn, Boolean repeater) {
    }

    /**
     * 목록·상세의 전학 1건 (학생은 요약만).
     * One transfer with the student's summary only.
     *
     * @param id               transfer
     * @param status           REQUESTED, ACCEPTED, REJECTED or CANCELLED
     * @param transferType     type
     * @param reason           reason
     * @param transferLetterNo letter number
     * @param rejectReason     why the receiving school said no
     * @param requestedAt      when requested
     * @param decidedAt        when accepted / rejected / cancelled
     * @param version          version (for accept / reject / cancel)
     * @param studentId        student
     * @param studentCode      student code
     * @param nameKh           name in Khmer
     * @param nameLatin        name in Latin letters
     * @param gender           M / F
     * @param dateOfBirth      date of birth
     * @param gradeId          grade at the sending school
     * @param fromSchoolId     sending school
     * @param fromSchoolName   its name
     * @param toSchoolId       receiving school
     * @param toSchoolName     its name
     */
    public record TransferRow(String id, String status, String transferType, String reason, String transferLetterNo,
            String rejectReason, String requestedAt, String decidedAt, int version, String studentId,
            String studentCode, String nameKh, String nameLatin, String gender, String dateOfBirth, Integer gradeId,
            String fromSchoolId, String fromSchoolName, String toSchoolId, String toSchoolName) {
    }

    /**
     * 학년도별 이력 요약 (성적 없음).
     * One year of the history summary (no scores).
     *
     * @param academicYear year, e.g. 2024-2025
     * @param gradeId      grade
     * @param schoolName   school
     * @param result       PROMOTED, REPEAT, GRADUATED, DROPPED_OUT or empty
     * @param status       enrollment status (empty for years before the system)
     * @param repeater     repeating that grade
     */
    public record HistoryYear(String academicYear, Integer gradeId, String schoolName, String result, String status,
            boolean repeater) {
    }

    /**
     * 전학 상세: 학생 요약과 연도별 이력.
     * A transfer with the student's yearly history summary.
     *
     * @param transfer the transfer
     * @param history  years, oldest first
     */
    public record TransferDetail(TransferRow transfer, List<HistoryYear> history) {
    }

    /**
     * 받는 학교 선택지.
     * A school to pick as the receiving school.
     *
     * @param id           school
     * @param nameKh       Khmer name
     * @param nameEn       English name
     * @param emisCode     EMIS code
     * @param districtName district (Khmer)
     * @param provinceName province (Khmer)
     */
    public record SchoolOption(String id, String nameKh, String nameEn, String emisCode, String districtName,
            String provinceName) {
    }

    private record Waiting(long id, long studentId, Long fromSchoolId, Long toSchoolId, String status, int version,
            Long fromEnrollmentId, boolean endedEnrollment) {
    }

    private static final String ROW_SQL = """
            select t.id, t.status, t.transfer_type, t.reason, t.transfer_letter_no, t.reject_reason, t.requested_at,
                   t.decided_at, t.version, s.id, s.student_code, s.name_kh, s.name_latin, s.gender, s.date_of_birth,
                   c.grade_id, t.from_school_id, fs.name_kh, t.to_school_id, ts.name_kh
            from student_transfers t
            join students s on s.id = t.student_id
            left join enrollments e on e.id = t.from_enrollment_id
            left join classes c on c.id = e.class_id
            left join schools fs on fs.id = t.from_school_id
            left join schools ts on ts.id = t.to_school_id
            """;

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final ClassService classes;
    private final SystemReads systemReads;
    private final SystemWrites systemWrites;
    private final FastStore store;
    private final Clock clock;
    private final TransactionTemplate userTx;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc         JDBC client
     * @param guard        access guard
     * @param audit        audit log
     * @param classes      class list caches
     * @param systemReads  narrow reads across schools
     * @param systemWrites writes across schools (accept, reject)
     * @param store        Redis (family summaries)
     * @param clock        clock
     * @param transactions transaction manager
     */
    public TransferService(JdbcClient jdbc, AccessGuard guard, AuditService audit, ClassService classes,
            SystemReads systemReads, SystemWrites systemWrites, FastStore store, Clock clock,
            PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.classes = classes;
        this.systemReads = systemReads;
        this.systemWrites = systemWrites;
        this.store = store;
        this.clock = clock;
        this.userTx = new TransactionTemplate(transactions);
    }

    // ---------------------------------------------------------------------------------------------
    // Request (API-TRF-01) and cancel (API-TRF-04) — the sending school, in its own scope
    // ---------------------------------------------------------------------------------------------

    /**
     * 전학 요청: 현재 등록을 끝내고 {@code REQUESTED} (학교 밖으로 가면 바로 {@code ACCEPTED}).
     * Requests a transfer: ends the student's ACTIVE enrollment ({@code TRANSFERRED_OUT}, or {@code COMPLETED} for a
     * level change after grade 6 or 9) and waits for the receiving school. {@code TO_OUTSIDE} has no receiving
     * school and is final at once. One waiting transfer per student ({@code TRANSFER_PENDING}, BR-013).
     *
     * @param t the request
     * @return the transfer
     */
    // req: API-TRF-01, FR-TRF-001, BR-010..013
    public TransferRow request(NewTransfer t) {
        String type = t.transferType();
        if (type == null || !REQUEST_TYPES.contains(type)) {
            throw fieldError("transferType", type == null ? FieldErrorCode.REQUIRED : FieldErrorCode.INVALID_VALUE);
        }
        String reason = required("reason", t.reason(), 300);
        String letter = optional("transferLetterNo", t.transferLetterNo(), 50);
        if (t.studentId() == null) {
            throw fieldError("studentId", FieldErrorCode.REQUIRED);
        }
        boolean outside = "TO_OUTSIDE".equals(type);
        if (outside != (t.toSchoolId() == null)) {
            throw fieldError("toSchoolId", outside ? FieldErrorCode.INVALID_VALUE : FieldErrorCode.REQUIRED);
        }
        if (!outside && !systemReads.read(() -> jdbc.sql("select count(*) from schools where id = ? and is_active")
                .param(t.toSchoolId()).query(Long.class).single() > 0)) {
            throw fieldError("toSchoolId", FieldErrorCode.INVALID_VALUE);
        }
        Long id = userTx.execute(status -> {
            CurrentUser user = guard.require(MANAGE);
            // the student's current school; locks the student row so two requests (or an enrollment change and a
            // request) for one student run one after the other — the partial unique index is the last guard
            Long fromSchool = jdbc.sql("select school_id from students where id = ? for update").param(t.studentId())
                    .query(Long.class).optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
            guard.requireSchool(MANAGE, fromSchool);
            if (fromSchool.equals(t.toSchoolId())) {
                throw fieldError("toSchoolId", FieldErrorCode.INVALID_VALUE);
            }
            if (jdbc.sql("select count(*) from student_transfers where student_id = ? and status = 'REQUESTED'")
                    .param(t.studentId()).query(Long.class).single() > 0) {
                throw new ApiException(ErrorCode.TRANSFER_PENDING);
            }
            record Enrollment(long id, String status, int gradeId, long yearId, LocalDate enrolledOn, int version) {
            }
            // the ACTIVE enrollment, else the latest one (a request between school years)
            Enrollment e = jdbc.sql("""
                            select e.id, e.status, c.grade_id, c.academic_year_id, e.enrolled_on, e.version
                            from enrollments e join classes c on c.id = e.class_id
                            where e.student_id = ?
                            order by case when e.status = 'ACTIVE' then 0 else 1 end, e.enrolled_on desc, e.id desc
                            fetch first 1 rows only""")
                    .param(t.studentId())
                    .query((rs, n) -> new Enrollment(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getLong(4),
                            rs.getDate(5).toLocalDate(), rs.getInt(6)))
                    .optional().orElse(null);
            if ("LEVEL_CHANGE".equals(type) && (e == null || (e.gradeId() != 6 && e.gradeId() != 9))) {
                throw fieldError("transferType", FieldErrorCode.INVALID_VALUE);   // only after grade 6 or 9
            }
            boolean ended = e != null && "ACTIVE".equals(e.status());
            if (ended) {
                // after grade 6 / 9, or between two years (code review M-3): the finished year stays complete, so the
                // student is still counted in it at this school (BR-061)
                boolean levelChange = "LEVEL_CHANGE".equals(type) || "BETWEEN_YEARS".equals(type);
                LocalDate leftOn = levelChange ? null : t.leftOn() != null ? t.leftOn() : SchoolTime.today(clock);
                if (leftOn != null && leftOn.isBefore(e.enrolledOn())) {
                    throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
                }
                String newStatus = levelChange ? "COMPLETED" : "TRANSFERRED_OUT";
                // conditional on the version read under the student lock (RA-5-04)
                if (jdbc.sql("""
                                update enrollments set status = ?, left_on = ?, leave_reason = ?, version = version + 1,
                                       updated_at = current_timestamp
                                where id = ? and version = ? and status = 'ACTIVE'""")
                        .params(newStatus, leftOn, levelChange ? null : reason, e.id(), e.version()).update() == 0) {
                    throw new ApiException(ErrorCode.VERSION_CONFLICT);
                }
                Map<String, Object> changed = new LinkedHashMap<>();
                changed.put("status", newStatus);
                if (leftOn != null) {
                    changed.put("leftOn", leftOn.toString());
                }
                audit.record(AuditEntry.of("UPDATE", "enrollments", e.id(), fromSchool, Map.of("status", "ACTIVE"),
                        changed));
                classes.evictAfterCommit(fromSchool, e.yearId());
            }
            Timestamp now = DbTime.timestamp(clock);
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            try {
                jdbc.sql("""
                                insert into student_transfers (student_id, from_school_id, to_school_id,
                                    from_enrollment_id, transfer_type, reason, transfer_letter_no, status,
                                    requested_by, requested_at, decided_by, decided_at, ended_enrollment)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .params(t.studentId(), fromSchool, t.toSchoolId(), e == null ? null : e.id(), type, reason,
                                letter, outside ? "ACCEPTED" : "REQUESTED", user.userId(), now,
                                outside ? user.userId() : null, outside ? now : null, ended)
                        .update(keys, "id");
            } catch (DuplicateKeyException dup) {
                throw new ApiException(ErrorCode.TRANSFER_PENDING);   // ux_student_transfers_waiting
            }
            long transferId = keys.getKeyAs(Number.class).longValue();
            Map<String, Object> created = new LinkedHashMap<>();
            created.put("studentId", t.studentId());
            created.put("toSchoolId", t.toSchoolId());
            created.put("transferType", type);
            created.put("reason", reason);
            created.put("transferLetterNo", letter);
            audit.record(AuditEntry.of("INSERT", "student_transfers", transferId, fromSchool, null, created));
            return transferId;
        });
        return read(id);
    }

    /**
     * 기다리는 전학 취소 (보내는 학교): 끝낸 등록을 되살림.
     * Cancels a waiting transfer (the sending school); the enrollment it ended becomes ACTIVE again.
     *
     * @param id      transfer
     * @param version version the client saw
     * @return the transfer
     */
    // req: API-TRF-04, FR-TRF-001
    public TransferRow cancel(long id, int version) {
        userTx.executeWithoutResult(status -> {
            CurrentUser user = guard.require(MANAGE);
            Waiting w = waiting(id, true);
            if (w.fromSchoolId() == null) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            guard.requireSchool(MANAGE, w.fromSchoolId());
            decide(w, version, "CANCELLED", null, user);
        });
        return read(id);
    }

    // ---------------------------------------------------------------------------------------------
    // Accept (API-TRF-03) and reject (API-TRF-04) — the receiving school; writes cross schools (ADR-011)
    // ---------------------------------------------------------------------------------------------

    /**
     * 수락: 같은 학생 기록에 새 등록, 현재 학교 이동 (한 트랜잭션).
     * Accepts a waiting transfer into one of the receiving school's classes, in one transaction: a new enrollment
     * on the same student record, the student's current school moves, the transfer is {@code ACCEPTED}. Of two
     * accepts at the same time one wins, the other gets {@code TRANSFER_NOT_PENDING}.
     *
     * @param id      transfer
     * @param version version the client saw
     * @param a       the class (and first day)
     * @return the transfer
     */
    // req: API-TRF-03, FR-TRF-002/003, BR-010/014
    public TransferRow accept(long id, int version, Acceptance a) {
        if (a == null || a.classId() == null) {
            throw fieldError("classId", FieldErrorCode.REQUIRED);
        }
        record Checked(CurrentUser user, long toSchool, long yearId, LocalDate yearStart) {
        }
        Checked checked = userTx.execute(status -> {
            CurrentUser user = guard.require(MANAGE);
            Waiting w = waiting(id, false);
            if (w.toSchoolId() == null) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            guard.requireSchool(MANAGE, w.toSchoolId());
            // the class must be the receiving school's own (read in the user's scope) and of a year not yet over
            // (code review m-2: no enrollment into a past year's class)
            record Cls(long schoolId, long yearId, LocalDate yearStart, LocalDate yearEnd) {
            }
            Cls cls = jdbc.sql("""
                            select c.school_id, c.academic_year_id, y.start_date, y.end_date
                            from classes c join academic_years y on y.id = c.academic_year_id where c.id = ?""")
                    .param(a.classId())
                    .query((rs, n) -> new Cls(rs.getLong(1), rs.getLong(2), rs.getDate(3).toLocalDate(),
                            rs.getDate(4).toLocalDate())).optional()
                    .orElseThrow(() -> fieldError("classId", FieldErrorCode.INVALID_VALUE));
            if (cls.schoolId() != w.toSchoolId() || cls.yearEnd().isBefore(SchoolTime.today(clock))) {
                throw fieldError("classId", FieldErrorCode.INVALID_VALUE);
            }
            // MN-09 / CX-2-02: the first day lies inside the receiving class's year
            if (a.enrolledOn() != null
                    && (a.enrolledOn().isAfter(cls.yearEnd()) || a.enrolledOn().isBefore(cls.yearStart()))) {
                throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
            }
            return new Checked(user, w.toSchoolId(), cls.yearId(), cls.yearStart());
        });
        // with no date: today, but not before the year starts (a transfer accepted in the holidays for next year)
        LocalDate today = SchoolTime.today(clock);
        LocalDate day = a.enrolledOn() != null ? a.enrolledOn()
                : today.isBefore(checked.yearStart()) ? checked.yearStart() : today;
        boolean repeater = Boolean.TRUE.equals(a.repeater());
        long studentId = systemWrites.write(() -> {
            Waiting w = lockWaiting(id, version);
            if (w.toSchoolId() == null || w.toSchoolId() != checked.toSchool()) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            // the student row is locked like a request does, so a re-enrollment at A cannot slip in between the
            // check below and the insert (code review m-1: that ended as a 500 from the unique index)
            jdbc.sql("select id from students where id = ? for update").param(w.studentId()).query(Long.class).single();
            // code review m-2: the first day at B is not before the last day at A
            if (w.fromEnrollmentId() != null) {
                LocalDate left = jdbc.sql("select left_on from enrollments where id = ?").param(w.fromEnrollmentId())
                        .query((rs, n) -> rs.getDate(1) == null ? null : rs.getDate(1).toLocalDate())
                        .optional().orElse(null);
                if (left != null && day.isBefore(left)) {
                    throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
                }
            }
            // BR-002: never two ACTIVE enrollments (the sending school may have enrolled the student again)
            jdbc.sql("""
                            select s.name_kh, c.name, sc.name_kh from enrollments e
                            join students s on s.id = e.student_id
                            join classes c on c.id = e.class_id join schools sc on sc.id = e.school_id
                            where e.student_id = ? and e.status = 'ACTIVE'""")
                    .param(w.studentId())
                    .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)})
                    .list().stream().findFirst().ifPresent(other -> {
                        throw new ApiException(ErrorCode.ALREADY_ENROLLED,
                                Map.of("studentName", other[0], "className", other[1], "schoolName", other[2]));
                    });
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.sql("""
                            insert into enrollments (student_id, class_id, school_id, enrolled_on, is_repeater)
                            values (?, ?, ?, ?, ?)""")
                    .params(w.studentId(), a.classId(), checked.toSchool(), day, repeater)
                    .update(keys, "id");
            long enrollmentId = keys.getKeyAs(Number.class).longValue();
            jdbc.sql("""
                            update students set school_id = ?, version = version + 1, updated_at = current_timestamp
                            where id = ?""")
                    .params(checked.toSchool(), w.studentId()).update();
            jdbc.sql("""
                            update student_transfers set status = 'ACCEPTED', to_enrollment_id = ?, decided_by = ?,
                                   decided_at = ?, version = version + 1
                            where id = ?""")
                    .params(enrollmentId, checked.user().userId(), DbTime.timestamp(clock), id).update();
            audit.record(AuditEntry.of("ACCEPT", "student_transfers", id, checked.toSchool(),
                    Map.of("status", "REQUESTED"), Map.of("status", "ACCEPTED", "toEnrollmentId", enrollmentId)));
            audit.record(AuditEntry.of("INSERT", "enrollments", enrollmentId, checked.toSchool(), null,
                    Map.of("studentId", w.studentId(), "classId", a.classId(), "enrolledOn", day.toString(),
                            "repeater", repeater, "transferId", id)));
            audit.record(AuditEntry.of("UPDATE", "students", w.studentId(), checked.toSchool(),
                    Map.of("schoolId", w.fromSchoolId() == null ? "" : w.fromSchoolId()),
                    Map.of("schoolId", checked.toSchool())));
            classes.evictAfterCommit(checked.toSchool(), checked.yearId());
            return w.studentId();
        });
        // the family's home shows the new school at once (60 s cache otherwise)
        ReportBookService.familySummaryKeys(studentId).forEach(store::delete);
        return read(id);
    }

    /**
     * 거절 (받는 학교, 사유 필수): 보내는 학교의 등록을 되살림.
     * Rejects a waiting transfer (the receiving school, reason required); the sending school's enrollment that the
     * request ended becomes ACTIVE again, so the student is not left without a school.
     *
     * @param id      transfer
     * @param version version the client saw
     * @param reason  why
     * @return the transfer
     */
    // req: API-TRF-04, FR-TRF-002
    public TransferRow reject(long id, int version, String reason) {
        String why = required("reason", reason, 300);
        record Checked(CurrentUser user, long toSchool) {
        }
        Checked checked = userTx.execute(status -> {
            CurrentUser user = guard.require(MANAGE);
            Waiting w = waiting(id, false);
            if (w.toSchoolId() == null) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            guard.requireSchool(MANAGE, w.toSchoolId());
            return new Checked(user, w.toSchoolId());
        });
        systemWrites.write(() -> {
            Waiting w = lockWaiting(id, version);
            decide(w, version, "REJECTED", why, checked.user());
            return null;
        });
        return read(id);
    }

    // ---------------------------------------------------------------------------------------------
    // Read (API-TRF-02, detail, school search)
    // ---------------------------------------------------------------------------------------------

    /**
     * 학교의 전학 목록 (들어오는 / 나가는, 최신순).
     * A school's transfers, newest first: {@code incoming} (to the school) or {@code outgoing} (from it). The
     * receiving school finds a student by code with {@code studentCode}. Student data is the summary only.
     *
     * @param schoolId    school
     * @param direction   {@code incoming} or {@code outgoing}
     * @param status      optional status filter
     * @param studentCode optional exact student code
     * @param cursor      paging cursor
     * @param limit       page size
     * @return the page
     */
    // req: API-TRF-02, FR-TRF-002 ("find the same student by code")
    public PageResponse<TransferRow> list(long schoolId, String direction, String status, String studentCode,
            String cursor, Integer limit) {
        userTx.executeWithoutResult(s -> guard.requireSchool(MANAGE, schoolId));
        boolean incoming = "incoming".equals(direction);
        if (!incoming && !"outgoing".equals(direction)) {
            throw fieldError("direction", FieldErrorCode.INVALID_VALUE);
        }
        if (status != null && !STATUSES.contains(status)) {
            throw fieldError("status", FieldErrorCode.INVALID_VALUE);
        }
        int size = Cursor.limit(limit);
        long before = Cursor.decode(cursor);
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder(ROW_SQL).append(incoming ? "where t.to_school_id = ?" : "where t.from_school_id = ?");
        params.add(schoolId);
        if (before > 0) {
            sql.append(" and t.id < ?");
            params.add(before);
        }
        if (status != null) {
            sql.append(" and t.status = ?");
            params.add(status);
        }
        if (studentCode != null && !studentCode.isBlank()) {
            sql.append(" and s.student_code = ?");
            params.add(studentCode.strip().toUpperCase(Locale.ROOT));
        }
        sql.append(" order by t.id desc limit ?");
        params.add(size + 1);
        // the receiving school cannot read the student yet (RLS): the summary columns are read with system scope,
        // only for this school's transfers (checked above)
        List<TransferRow> rows = systemReads.read(() -> jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> row(rs)).list());
        if (incoming) {
            rows = rows.stream().map(TransferService::receiverView).toList();
        }
        return Cursor.page(rows, size, r -> Long.parseLong(r.id()));
    }

    /**
     * 전학 상세 (학생 요약 + 연도별 이력, 성적 없음).
     * One transfer with the student's yearly history summary (year, grade, school, result; no scores).
     *
     * @param id transfer
     * @return the detail
     */
    // req: API-TRF-02, FR-TRF-002, PM 2026-12-10 (summary only)
    public TransferDetail get(long id) {
        Boolean sender = userTx.execute(s -> {
            guard.require(MANAGE);
            Waiting w = waiting(id, false);
            return requireEitherSchool(w);
        });
        return systemReads.read(() -> {
            TransferRow row = jdbc.sql(ROW_SQL + "where t.id = ?").param(id).query((rs, n) -> row(rs)).single();
            TransferRow t = Boolean.TRUE.equals(sender) ? row : receiverView(row);
            // S7-SEC-01: the history helps decide; once decided, neither school may follow the student's later years
            if (!"REQUESTED".equals(t.status())) {
                return new TransferDetail(t, List.of());
            }
            List<HistoryYear> history = jdbc.sql("""
                            select h.academic_year_name, h.grade_id, coalesce(sc.name_kh, h.school_name_text), h.result,
                                   h.status, h.is_repeater
                            from v_student_history h left join schools sc on sc.id = h.school_id
                            where h.student_id = ?
                            order by h.start_year, h.grade_id""")
                    .param(Long.parseLong(t.studentId()))
                    .query((rs, n) -> new HistoryYear(rs.getString(1), (Integer) rs.getObject(2, Integer.class),
                            rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6)))
                    .list();
            return new TransferDetail(t, history);
        });
    }

    /**
     * 받는 학교 찾기 (전국, 이름·EMIS 코드).
     * Finds receiving schools anywhere in the country by Khmer or English name or EMIS code (at most 20). A school's
     * name and place are public; nothing else is returned.
     *
     * @param q at least 2 characters
     * @return schools
     */
    // req: API-TRF-01 (pick the receiving school), FR-TRF-001, NT-03
    public List<SchoolOption> schools(String q) {
        userTx.executeWithoutResult(s -> guard.require(MANAGE));
        if (q == null || q.strip().length() < 2) {
            return List.of();
        }
        String text = q.strip();
        String like = Like.containsLower(text);
        return systemReads.read(() -> jdbc.sql("""
                        select s.id, s.name_kh, s.name_en, s.emis_code, d.name_kh, p.name_kh
                        from schools s join districts d on d.id = s.district_id join provinces p on p.id = d.province_id
                        where s.is_active and (s.name_kh like ? or s.name_en ilike ? or s.emis_code = ?)
                        order by s.name_kh, s.id fetch first 20 rows only""")
                .params(Like.contains(text), like, text.toUpperCase(Locale.ROOT))
                .query((rs, n) -> new SchoolOption(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)))
                .list());
    }

    // ---------------------------------------------------------------------------------------------

    /** Reads a transfer the caller may see (RLS: one of its schools); {@code forUpdate} locks it. */
    private Waiting waiting(long id, boolean forUpdate) {
        return jdbc.sql("""
                        select id, student_id, from_school_id, to_school_id, status, version, from_enrollment_id,
                               ended_enrollment
                        from student_transfers where id = ?""" + (forUpdate ? " for update" : ""))
                .param(id)
                .query((rs, n) -> new Waiting(rs.getLong(1), rs.getLong(2), rs.getObject(3, Long.class),
                        rs.getObject(4, Long.class), rs.getString(5), rs.getInt(6), rs.getObject(7, Long.class),
                        rs.getBoolean(8)))
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    /** In the system write: the transfer under a row lock, still waiting and at the version the user saw. */
    private Waiting lockWaiting(long id, int version) {
        Waiting w = waiting(id, true);
        if (!"REQUESTED".equals(w.status())) {
            throw new ApiException(ErrorCode.TRANSFER_NOT_PENDING);
        }
        if (w.version() != version) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        return w;
    }

    /** Cancels or rejects: the transfer ends, the enrollment it ended becomes ACTIVE again. */
    private void decide(Waiting w, int version, String status, String rejectReason, CurrentUser user) {
        if (!"REQUESTED".equals(w.status())) {
            throw new ApiException(ErrorCode.TRANSFER_NOT_PENDING);
        }
        if (jdbc.sql("""
                        update student_transfers set status = ?, reject_reason = ?, decided_by = ?, decided_at = ?,
                               version = version + 1
                        where id = ? and status = 'REQUESTED' and version = ?""")
                .params(status, rejectReason, user.userId(), DbTime.timestamp(clock), w.id(), version).update() == 0) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", status);
        if (rejectReason != null) {
            after.put("rejectReason", rejectReason);
        }
        audit.record(AuditEntry.of("REJECTED".equals(status) ? "REJECT" : "CANCEL", "student_transfers", w.id(),
                "REJECTED".equals(status) ? w.toSchoolId() : w.fromSchoolId(), Map.of("status", "REQUESTED"), after));
        if (w.endedEnrollment() && w.fromEnrollmentId() != null) {
            // the student row is locked as accept does, so a re-enrollment at the same moment waits and the check
            // below sees it (MN-05: otherwise the partial unique index ends the request as a server error)
            jdbc.sql("select id from students where id = ? for update").param(w.studentId()).query(Long.class).single();
            // back to ACTIVE — unless the student was enrolled again meanwhile (BR-002: one ACTIVE enrollment)
            int restored = jdbc.sql("""
                            update enrollments set status = 'ACTIVE', left_on = null, leave_reason = null,
                                   version = version + 1, updated_at = current_timestamp
                            where id = ? and status in ('TRANSFERRED_OUT', 'COMPLETED')
                              and not exists (select 1 from enrollments o where o.student_id = enrollments.student_id
                                              and o.status = 'ACTIVE')""")
                    .param(w.fromEnrollmentId()).update();
            if (restored == 1) {
                audit.record(AuditEntry.of("UPDATE", "enrollments", w.fromEnrollmentId(), w.fromSchoolId(), null,
                        Map.of("status", "ACTIVE", "transferId", w.id())));
                long year = jdbc.sql("select c.academic_year_id from enrollments e join classes c on c.id = e.class_id "
                        + "where e.id = ?").param(w.fromEnrollmentId()).query(Long.class).single();
                classes.evictAfterCommit(w.fromSchoolId(), year);
            }
        }
    }

    /** The caller must manage one of the two schools; {@code true} when it manages the sending school. */
    private boolean requireEitherSchool(Waiting w) {
        Long[] schools = {w.fromSchoolId(), w.toSchoolId()};
        for (int i = 0; i < schools.length; i++) {
            if (schools[i] == null) {
                continue;
            }
            try {
                guard.requireSchool(MANAGE, schools[i]);
                return i == 0;
            } catch (ApiException outside) {
                // try the other school
            }
        }
        throw new ApiException(ErrorCode.NOT_FOUND);
    }

    /**
     * 받는 학교가 보는 행: 거절·취소된 전학은 생년월일을 숨김.
     * The row as the receiving school sees it: once a transfer was rejected or cancelled the student never came, so
     * the date of birth is no longer shown (security review S7-SEC-01, rest).
     */
    // req: S7-SEC-01, PM 2026-12-10 (summary only until accepted)
    static TransferRow receiverView(TransferRow r) {
        if (!"REJECTED".equals(r.status()) && !"CANCELLED".equals(r.status())) {
            return r;
        }
        return new TransferRow(r.id(), r.status(), r.transferType(), r.reason(), r.transferLetterNo(),
                r.rejectReason(), r.requestedAt(), r.decidedAt(), r.version(), r.studentId(), r.studentCode(),
                r.nameKh(), r.nameLatin(), r.gender(), null, r.gradeId(), r.fromSchoolId(), r.fromSchoolName(),
                r.toSchoolId(), r.toSchoolName());
    }

    private TransferRow read(long id) {
        return systemReads.read(() -> jdbc.sql(ROW_SQL + "where t.id = ?").param(id).query((rs, n) -> row(rs))
                .single());
    }

    private static TransferRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp decided = rs.getTimestamp(8);
        return new TransferRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getTimestamp(7).toInstant().toString(),
                decided == null ? null : decided.toInstant().toString(), rs.getInt(9), rs.getString(10),
                rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14),
                rs.getDate(15).toLocalDate().toString(), (Integer) rs.getObject(16, Integer.class), rs.getString(17),
                rs.getString(18), rs.getString(19), rs.getString(20));
    }

    private static String required(String field, String value, int max) {
        if (value == null || value.isBlank()) {
            throw fieldError(field, FieldErrorCode.REQUIRED);
        }
        return optional(field, value, max);
    }

    private static String optional(String field, String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        if (v.length() > max) {
            throw fieldError(field, FieldErrorCode.TOO_LONG);
        }
        return v;
    }

    private static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }
}
