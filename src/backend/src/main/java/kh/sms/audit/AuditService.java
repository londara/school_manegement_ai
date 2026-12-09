package kh.sms.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import kh.sms.shared.db.DatabaseKind;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.security.CurrentUsers;
import kh.sms.shared.web.RequestIds;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 감사 로그 기록: 업무 변경과 같은 트랜잭션, 추가 전용, 학교·일자별 해시 체인.
 * Writes audit records in the same transaction as the business change; append-only; hash chain per
 * school and day (ADR-005).
 *
 * <p>Chain: {@code hash = sha256(prev_hash | created_at | user | school | request | action | table | record |
 * reason | old | new)}. JSON is canonical (keys sorted) so the hash can be recomputed from the stored jsonb.
 * On PostgreSQL an advisory lock per school keeps the chain in order.
 */
// req: FR-OPS-001, BR-056, NFR-OPS-AUDIT, ADR-005
@Service
public class AuditService {

    /** Day boundary of the chain (school days are in Cambodian time). */
    static final ZoneId CHAIN_ZONE = ZoneId.of("Asia/Phnom_Penh");
    private static final int LOCK_CLASS = 7101;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DatabaseKind db;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc JDBC client
     * @param json JSON mapper
     * @param db   database kind
     */
    public AuditService(JdbcClient jdbc, JsonMapper json, DatabaseKind db) {
        this.jdbc = jdbc;
        this.json = json;
        this.db = db;
    }

    /**
     * 감사 기록을 남긴다. 호출자의 트랜잭션 안에서만 (MANDATORY).
     * Records an audit entry; must run inside the caller's transaction.
     *
     * @param entry what changed
     */
    // req: ADR-005 #1–3
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditEntry entry) {
        Objects.requireNonNull(entry.action(), "action");
        Objects.requireNonNull(entry.tableName(), "tableName");
        long chainKey = entry.schoolId() == null ? 0L : entry.schoolId();
        Instant createdAt;
        if (db.postgres()) {
            // RA-4-03: the time comes from the database, read after the chain lock is held (left to right in one
            // statement, no extra round trip). The chain's order then follows the lock order even when the clocks
            // of several API pods differ; an app clock running behind could otherwise put a link before its
            // predecessor and the nightly check would report the chain as broken.
            createdAt = jdbc.sql("select pg_advisory_xact_lock(?, ?), clock_timestamp()")
                    .param(LOCK_CLASS).param((int) (chainKey % Integer.MAX_VALUE))
                    .query((rs, n) -> rs.getTimestamp(2).toInstant()).single();
        } else {
            createdAt = DbTime.now(Clock.systemUTC());
        }
        String prevHash = previousHash(chainKey, createdAt);
        Long userId = CurrentUsers.find().map(u -> u.userId()).orElse(null);
        String requestId = RequestIds.current();
        String oldJson = canonical(entry.oldData());
        String newJson = canonical(entry.newData());
        String hash = hash(prevHash, createdAt, userId, entry.schoolId(), requestId, entry.action(),
                entry.tableName(), entry.recordId(), entry.reason(), oldJson, newJson);

        jdbc.sql("insert into audit_logs (created_at, user_id, school_id, request_id, action, table_name, record_id,"
                        + " reason, old_data, new_data, prev_hash, hash) values (?, ?, ?, ?, ?, ?, ?, ?, "
                        + db.jsonParam() + ", " + db.jsonParam() + ", ?, ?)")
                .param(Timestamp.from(createdAt)).param(userId).param(entry.schoolId()).param(requestId)
                .param(entry.action()).param(entry.tableName()).param(entry.recordId()).param(entry.reason())
                .param(oldJson).param(newJson).param(prevHash).param(hash)
                .update();
    }

    /**
     * 하루치 체인을 다시 계산해 검증한다 (야간 작업에서 사용).
     * Recomputes one day's chain for one school; used by the nightly check.
     *
     * @param day      day (Cambodian time)
     * @param schoolId school ID or {@code null} for system-wide records
     * @return IDs of records whose hash does not match (empty = chain intact)
     */
    // req: ADR-005 #5, TM-013
    @Transactional(readOnly = true)
    public List<Long> verifyDay(LocalDate day, Long schoolId) {
        long chainKey = schoolId == null ? 0L : schoolId;
        Instant from = day.atStartOfDay(CHAIN_ZONE).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(CHAIN_ZONE).toInstant();
        List<Long> broken = new ArrayList<>();
        String[] expectedPrev = {null};
        jdbc.sql("""
                        select id, created_at, user_id, school_id, request_id, action, table_name, record_id,
                               reason, cast(old_data as varchar) as old_data, cast(new_data as varchar) as new_data,
                               prev_hash, hash
                        from audit_logs
                        where coalesce(school_id, 0) = ? and created_at >= ? and created_at < ?
                        order by created_at, id""")
                .param(chainKey).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query(rs -> {
                    String prev = rs.getString("prev_hash");
                    Instant createdAt = rs.getTimestamp("created_at").toInstant();
                    Long userId = (Long) rs.getObject("user_id", Long.class);
                    Long sId = (Long) rs.getObject("school_id", Long.class);
                    Long recordId = (Long) rs.getObject("record_id", Long.class);
                    String recomputed = hash(prev, createdAt, userId, sId, rs.getString("request_id"),
                            rs.getString("action"), rs.getString("table_name"), recordId, rs.getString("reason"),
                            recanonical(rs.getString("old_data")), recanonical(rs.getString("new_data")));
                    boolean linkOk = Objects.equals(prev, expectedPrev[0]);
                    if (!linkOk || !recomputed.equals(rs.getString("hash"))) {
                        broken.add(rs.getLong("id"));
                    }
                    expectedPrev[0] = rs.getString("hash");
                });
        return broken;
    }

    // req: ADR-005 #2, NFR-PERF-03 — the last link of today's chain: one row from the chain index (V72), not the day
    private String previousHash(long chainKey, Instant now) {
        Instant dayStart = now.atZone(CHAIN_ZONE).toLocalDate().atStartOfDay(CHAIN_ZONE).toInstant();
        return jdbc.sql("""
                        select hash from audit_logs
                        where coalesce(school_id, 0) = ? and created_at >= ?
                        order by created_at desc, id desc
                        limit 1""")
                .param(chainKey).param(Timestamp.from(dayStart))
                .query(String.class)
                .optional().orElse(null);
    }

    /**
     * 키를 정렬한 JSON (해시 재계산 가능).
     * JSON with sorted keys so the hash can be recomputed from stored data.
     */
    String canonical(Map<String, ?> data) {
        if (data == null) {
            return null;
        }
        return json.writeValueAsString(sorted(data));
    }

    private String recanonical(String stored) {
        if (stored == null) {
            return null;
        }
        Object tree = json.readValue(stored, Object.class);
        return json.writeValueAsString(sorted(tree));
    }

    @SuppressWarnings("unchecked")
    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> map) {
            TreeMap<String, Object> out = new TreeMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), sorted(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(AuditService::sorted).toList();
        }
        return value;
    }

    static String hash(String prevHash, Instant createdAt, Long userId, Long schoolId, String requestId,
            String action, String table, Long recordId, String reason, String oldJson, String newJson) {
        String input = String.join("|", String.valueOf(prevHash), createdAt.toString(), String.valueOf(userId),
                String.valueOf(schoolId), String.valueOf(requestId), action, table, String.valueOf(recordId),
                String.valueOf(reason), String.valueOf(oldJson), String.valueOf(newJson));
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
