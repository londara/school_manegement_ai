package kh.sms.audit;

import java.util.Map;

/**
 * 감사 기록 하나 (무엇이 바뀌었는지).
 * One audit record: what changed.
 *
 * @param action    INSERT, UPDATE, DELETE, LOCK, UNLOCK, PUBLISH, RESET_PASSWORD ...
 * @param tableName table that changed
 * @param recordId  ID of the changed row
 * @param schoolId  school the change belongs to (for scoping and the per-school chain), may be {@code null}
 * @param oldData   changed fields before (only the changed fields), may be {@code null}
 * @param newData   changed fields after, may be {@code null}
 * @param reason    reason given by the user (e.g. unlock reason), may be {@code null}
 */
// req: FR-OPS-001, BR-056, ADR-005 #3
public record AuditEntry(
        String action,
        String tableName,
        Long recordId,
        Long schoolId,
        Map<String, ?> oldData,
        Map<String, ?> newData,
        String reason) {

    /**
     * 이유 없는 기록.
     * Creates an entry without a reason.
     *
     * @param action    action
     * @param tableName table
     * @param recordId  row ID
     * @param schoolId  school ID or {@code null}
     * @param oldData   old values
     * @param newData   new values
     * @return the entry
     */
    public static AuditEntry of(String action, String tableName, Long recordId, Long schoolId,
            Map<String, ?> oldData, Map<String, ?> newData) {
        return new AuditEntry(action, tableName, recordId, schoolId, oldData, newData, null);
    }
}
