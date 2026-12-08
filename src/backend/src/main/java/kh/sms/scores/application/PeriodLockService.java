package kh.sms.scores.application;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUser;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 학교별 평가 기간 잠금.
 * Locks a test period for one school (AMB-002): test periods are national, but each school's director decides
 * when its scores are final. A lock makes the school's score sheets read-only (also enforced by a database
 * trigger, V70); unlocking needs a reason. Both are audited. Locking twice or unlocking an unlocked period
 * changes nothing.
 */
// req: API-CAL-06, API-CAL-07, FR-SCO-004, BR-034, AMB-002, S4-T04
@Service
public class PeriodLockService {

    static final String APPROVE = "SCORE_APPROVE";
    static final int REASON_MAX = 500;

    /**
     * 학교의 기간 잠금 상태.
     * Lock state of a period for a school.
     *
     * @param periodId period
     * @param schoolId school
     * @param locked   locked for this school
     * @param lockedAt when ({@code null} when not locked)
     * @param lockedBy user ID ({@code null} when not locked)
     */
    public record PeriodLock(String periodId, String schoolId, boolean locked, String lockedAt, String lockedBy) {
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
    public PeriodLockService(JdbcClient jdbc, AccessGuard guard, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
    }

    /**
     * 기간 잠금 (학교 교장, SCORE_APPROVE).
     * Locks the period for the school.
     *
     * @param schoolId school
     * @param periodId period
     * @return the lock state
     */
    // req: API-CAL-06, BR-034
    @Transactional
    public PeriodLock lock(long schoolId, long periodId) {
        CurrentUser user = guard.require(APPROVE);
        guard.requireSchool(APPROVE, schoolId);
        requirePeriod(periodId);
        int rows = jdbc.sql("""
                        insert into assessment_period_locks (assessment_period_id, school_id, locked_by)
                        values (?, ?, ?) on conflict do nothing""")
                .param(periodId).param(schoolId).param(user.userId()).update();
        if (rows > 0) {
            audit.record(AuditEntry.of("INSERT", "assessment_period_locks", periodId, schoolId, null,
                    Map.of("periodId", periodId, "schoolId", schoolId)));
        }
        return state(schoolId, periodId);
    }

    /**
     * 기간 잠금 해제 (사유 필수, 감사 기록).
     * Unlocks the period for the school; the reason is required and kept in the audit log.
     *
     * @param schoolId school
     * @param periodId period
     * @param reason   why (required)
     * @return the lock state
     */
    // req: API-CAL-07, BR-034, UC-005 A-2
    @Transactional
    public PeriodLock unlock(long schoolId, long periodId, String reason) {
        guard.require(APPROVE);
        guard.requireSchool(APPROVE, schoolId);
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) {
            throw fieldError("reason", FieldErrorCode.REQUIRED);
        }
        if (why.length() > REASON_MAX) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(new FieldViolation("reason", FieldErrorCode.TOO_LONG, Map.of("max", REASON_MAX))),
                    Map.of());
        }
        requirePeriod(periodId);
        PeriodLock before = state(schoolId, periodId);
        int rows = jdbc.sql("delete from assessment_period_locks where assessment_period_id = ? and school_id = ?")
                .param(periodId).param(schoolId).update();
        if (rows > 0) {
            Map<String, Object> old = new LinkedHashMap<>();
            old.put("periodId", periodId);
            old.put("lockedAt", before.lockedAt());
            old.put("lockedBy", before.lockedBy());
            audit.record(AuditEntry.of("DELETE", "assessment_period_locks", periodId, schoolId, old,
                    Map.of("periodId", periodId, "reason", why)));
        }
        return state(schoolId, periodId);
    }

    /**
     * 학교에서 잠긴 기간 ID (학년도 1개).
     * IDs of the year's periods locked for the school; the caller must be allowed to see the school.
     *
     * @param schoolId school
     * @param yearId   year
     * @return locked period IDs
     */
    // req: S4-T04 (period list shows the lock of the user's school)
    @Transactional(readOnly = true)
    public Set<String> lockedPeriods(long schoolId, long yearId) {
        guard.requireSchoolInScope(guard.scopeOfAnyRole(), schoolId);
        return new HashSet<>(jdbc.sql("""
                        select l.assessment_period_id from assessment_period_locks l
                        join assessment_periods p on p.id = l.assessment_period_id
                        where l.school_id = ? and p.academic_year_id = ?""")
                .param(schoolId).param(yearId).query(String.class).list());
    }

    /**
     * 잠금 여부 (권한 확인 없음, 같은 트랜잭션에서 사용).
     * Whether the period is locked for the school; no permission check (callers check first).
     *
     * @param schoolId school
     * @param periodId period
     * @return locked
     */
    public boolean isLocked(long schoolId, long periodId) {
        return jdbc.sql("select count(*) from assessment_period_locks where assessment_period_id = ? and school_id = ?")
                .param(periodId).param(schoolId).query(Integer.class).single() > 0;
    }

    private PeriodLock state(long schoolId, long periodId) {
        return jdbc.sql("""
                        select locked_at, locked_by from assessment_period_locks
                        where assessment_period_id = ? and school_id = ?""")
                .param(periodId).param(schoolId)
                .query((rs, n) -> new PeriodLock(String.valueOf(periodId), String.valueOf(schoolId), true,
                        rs.getTimestamp(1).toInstant().toString(), rs.getString(2)))
                .optional()
                .orElse(new PeriodLock(String.valueOf(periodId), String.valueOf(schoolId), false, null, null));
    }

    private void requirePeriod(long periodId) {
        if (jdbc.sql("select count(*) from assessment_periods where id = ?").param(periodId).query(Integer.class)
                .single() == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    private static ApiException fieldError(String field, FieldErrorCode code) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(), List.of(FieldViolation.of(field, code)),
                Map.of());
    }
}
