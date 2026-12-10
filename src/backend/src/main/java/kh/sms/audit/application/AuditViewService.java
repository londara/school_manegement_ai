package kh.sms.audit.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import kh.sms.shared.config.SchoolTime;
import kh.sms.shared.db.SystemReads;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.logging.PiiMask;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.AccessScope;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 감사 로그 조회: 한 레코드의 이력, 한 사용자의 변경 (최대 31일).
 * Reads the audit log (API-AUD-01, 02): the history of one record, or what one user changed in at most 31 days.
 * A school director sees only their own school's records; personal data in the old and new values is shown
 * masked, as everywhere else in the API.
 *
 * <p>The permission and scope are checked as the user; the read itself runs with system scope (ADR-011 #8) and is
 * limited in SQL to the schools of the user's {@code AUDIT_VIEW} roles. Records without a school (system changes)
 * are shown only to nationwide roles.
 */
// req: API-AUD-01, API-AUD-02, FR-OPS-001, NFR-SEC-PII, S7-T09
@Service
public class AuditViewService {

    /** Permission. */
    static final String VIEW = "AUDIT_VIEW";
    /** Longest user search, in days (both ends included). */
    public static final int MAX_DAYS = 31;

    private static final String HIDDEN = "[hidden]";
    /** Keys whose values are never shown (lower case, matched as parts of the key). */
    private static final List<String> SECRET_KEYS = List.of("password", "token", "secret", "hash", "chat_id",
            "chatid", "_enc", "national_id", "nationalid", "id_poor", "idpoor", "disability", "health", "code_hash");

    /**
     * 감사 기록 한 건 (개인정보 마스킹).
     * One audit record, personal data masked.
     *
     * @param id        record ID
     * @param createdAt when
     * @param userId    who ({@code null}: the system)
     * @param userName  their display name
     * @param schoolId  school ({@code null}: not a school's data)
     * @param action    what (INSERT, UPDATE, ...)
     * @param tableName which table
     * @param recordId  which row
     * @param reason    the reason given
     * @param oldData   changed fields before (masked)
     * @param newData   changed fields after (masked)
     */
    public record AuditLogView(String id, Instant createdAt, String userId, String userName, String schoolId,
            String action, String tableName, String recordId, String reason, Object oldData, Object newData) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final SystemReads systemReads;
    private final JsonMapper json;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc        JDBC client
     * @param guard       permission checks
     * @param systemReads system-scope reads
     * @param json        JSON mapper
     */
    public AuditViewService(JdbcClient jdbc, AccessGuard guard, SystemReads systemReads, JsonMapper json) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.systemReads = systemReads;
        this.json = json;
    }

    /**
     * 감사 로그 검색: {@code tableName}+{@code recordId} 또는 {@code userId}+{@code from}+{@code to} (최대 31일).
     * Searches the audit log, newest first: either one record's history ({@code tableName} and {@code recordId}),
     * or one user's changes between {@code from} and {@code to} (Cambodian dates, both included, at most 31 days).
     *
     * @param tableName table (record history)
     * @param recordId  row (record history)
     * @param userId    user (user's changes)
     * @param from      first day (user's changes)
     * @param to        last day (user's changes)
     * @param cursor    next page
     * @param limit     records per page
     * @return one page of records
     */
    // req: API-AUD-01, API-AUD-02
    public PageResponse<AuditLogView> search(String tableName, Long recordId, Long userId, LocalDate from,
            LocalDate to, String cursor, Integer limit) {
        AccessScope scope = guard.scopeFor(VIEW);
        int size = Cursor.limit(limit);
        long before = Cursor.decode(cursor);
        StringBuilder where = new StringBuilder();
        List<Object> params = new ArrayList<>();
        if (tableName != null && !tableName.isBlank()) {
            if (recordId == null) {
                throw invalid("recordId", FieldErrorCode.REQUIRED, Map.of());
            }
            where.append("a.table_name = ? and a.record_id = ?");
            params.add(tableName.trim());
            params.add(recordId);
        } else {
            if (userId == null) {
                throw invalid(recordId != null ? "tableName" : "userId", FieldErrorCode.REQUIRED, Map.of());
            }
            if (from == null || to == null) {
                throw invalid(from == null ? "from" : "to", FieldErrorCode.REQUIRED, Map.of());
            }
            if (to.isBefore(from)) {
                throw new ApiException(ErrorCode.INVALID_DATE_RANGE);
            }
            if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
                throw invalid("to", FieldErrorCode.MAX_EXCEEDED, Map.of("max", MAX_DAYS));
            }
            // the (user_id, created_at) index, and only the months of the range are read
            where.append("a.user_id = ? and a.created_at >= ? and a.created_at < ?");
            params.add(userId);
            params.add(Timestamp.from(from.atStartOfDay(SchoolTime.ZONE).toInstant()));
            params.add(Timestamp.from(to.plusDays(1).atStartOfDay(SchoolTime.ZONE).toInstant()));
        }
        if (before > 0) {
            where.append(" and a.id < ?");
            params.add(before);
        }
        if (!scope.all()) {
            where.append(" and a.school_id in (select s.id from schools s join districts d on d.id = s.district_id"
                    + " where ").append(scopeFilter(scope, params)).append(')');
        }
        String sql = """
                select a.id, a.created_at, a.user_id, u.display_name, a.school_id, a.action, a.table_name,
                       a.record_id, a.reason, cast(a.old_data as varchar) as old_data,
                       cast(a.new_data as varchar) as new_data
                from audit_logs a left join users u on u.id = a.user_id
                where %s
                order by a.id desc
                limit ?""".formatted(where);
        params.add(size + 1);
        List<AuditLogView> rows = systemReads.read(() -> {
            var spec = jdbc.sql(sql);
            for (Object p : params) {
                spec = spec.param(p);
            }
            return spec.query(this::row).list();
        });
        return Cursor.page(rows, size, r -> Long.parseLong(r.id()));
    }

    /** The schools of the scope: listed ones, or those in its districts or provinces. */
    private static String scopeFilter(AccessScope scope, List<Object> params) {
        List<String> parts = new ArrayList<>();
        addIn(parts, params, "s.id", scope.schoolIds());
        addIn(parts, params, "s.district_id", scope.districtIds());
        addIn(parts, params, "d.province_id", scope.provinceIds());
        return parts.isEmpty() ? "1 = 0" : String.join(" or ", parts);
    }

    private static void addIn(List<String> parts, List<Object> params, String column, Set<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        parts.add(column + " in (" + String.join(", ", java.util.Collections.nCopies(ids.size(), "?")) + ")");
        params.addAll(ids);
    }

    private AuditLogView row(ResultSet rs, int n) throws SQLException {
        return new AuditLogView(String.valueOf(rs.getLong("id")), rs.getTimestamp("created_at").toInstant(),
                id(rs.getObject("user_id", Long.class)), rs.getString("display_name"),
                id(rs.getObject("school_id", Long.class)), rs.getString("action"), rs.getString("table_name"),
                id(rs.getObject("record_id", Long.class)), rs.getString("reason"), masked(rs.getString("old_data")),
                masked(rs.getString("new_data")));
    }

    private Object masked(String stored) {
        if (stored == null) {
            return null;
        }
        return mask(null, json.readValue(stored, Object.class));
    }

    /**
     * 개인정보 마스킹: 전화·이메일은 일부만, 비밀·민감 값은 숨김.
     * Masks personal data in a stored value: phones and e-mail addresses partly, secrets and sensitive values
     * completely. A value already masked or marked {@code [encrypted]} is shown as it is.
     *
     * @param key   the value's key ({@code null} at the top)
     * @param value the value
     * @return the masked value
     */
    // req: NFR-SEC-PII, API SEC-07
    public static Object mask(String key, Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), mask(String.valueOf(k), v)));
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(v -> mask(key, v)).toList();
        }
        if (key == null || value == null) {
            return value;
        }
        String k = key.toLowerCase(Locale.ROOT);
        String text = String.valueOf(value);
        boolean marked = text.contains("*") || text.startsWith("[");
        if (SECRET_KEYS.stream().anyMatch(k::contains)) {
            return marked ? text : HIDDEN;
        }
        if (k.contains("phone")) {
            return marked ? text : PiiMask.maskPhone(text);
        }
        if (k.contains("email")) {
            return marked ? text : PiiMask.maskEmail(text);
        }
        return value;
    }

    private static String id(Long value) {
        return value == null ? null : String.valueOf(value);
    }

    private static ApiException invalid(String field, FieldErrorCode code, Map<String, Object> args) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                List.of(new FieldViolation(field, code, args)), Map.of());
    }
}
