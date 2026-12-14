package kh.sms.audit;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import kh.sms.jobs.FileStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 감사 체인의 일별 앵커 (데이터베이스 밖에 보관).
 * Daily anchors of the audit hash chains, kept outside the database (release audit SEC-06).
 *
 * <p>The chain proves that no record of a day was changed, but someone with database-owner access could delete a
 * whole day of one school, or recompute a day's chain after editing it, and the chain would still look intact. The
 * nightly check therefore writes, per day, each chain's record count and last hash to the object store (not the
 * database), and on later nights compares the database with what was written. The object store's
 * {@code audit-anchors/} prefix should be write-once (S3 Object Lock, see {@code security/prod-gate-checklist.md}),
 * so the worker's storage key cannot rewrite an anchor either.
 */
// req: ADR-005 #5, TM-013, SEC-06 (release audit: anchor outside the database)
@Component
public class AuditAnchors {

    /** Object-store prefix of the anchors. */
    public static final String PREFIX = "audit-anchors/";

    /**
     * 체인 하나의 하루 요약.
     * One chain's day: how many records and the hash of the last.
     *
     * @param count records
     * @param last  hash of the last record
     */
    public record Link(long count, String last) {
    }

    private final JdbcClient jdbc;
    private final FileStore files;
    private final JsonMapper json;

    /**
     * 생성자.
     * Creates the anchors.
     *
     * @param jdbc  JDBC client
     * @param files object store
     * @param json  JSON mapper
     */
    public AuditAnchors(JdbcClient jdbc, FileStore files, JsonMapper json) {
        this.jdbc = jdbc;
        this.files = files;
        this.json = json;
    }

    /**
     * 데이터베이스에 있는 그날의 체인들 (체인 키 → 요약).
     * The day's chains as the database holds them now; the key is the school, 0 for records without a school.
     *
     * @param day day (in {@link AuditService#CHAIN_ZONE})
     * @return chain key → count and last hash, sorted by key
     */
    public Map<Long, Link> current(LocalDate day) {
        Timestamp from = Timestamp.from(day.atStartOfDay(AuditService.CHAIN_ZONE).toInstant());
        Timestamp to = Timestamp.from(day.plusDays(1).atStartOfDay(AuditService.CHAIN_ZONE).toInstant());
        Map<Long, Link> chains = new TreeMap<>();
        // one pass over the day on the chain index (V72): count and last hash per chain
        jdbc.sql("""
                        select k, n, hash from (
                            select coalesce(school_id, 0) as k, hash,
                                   count(*) over (partition by coalesce(school_id, 0)) as n,
                                   row_number() over (partition by coalesce(school_id, 0)
                                                      order by created_at desc, id desc) as rn
                            from audit_logs where created_at >= ? and created_at < ?) t
                        where rn = 1""")
                .param(from).param(to)
                .query(rs -> {
                    chains.put(rs.getLong("k"), new Link(rs.getLong("n"), rs.getString("hash")));
                });
        return chains;
    }

    /**
     * 저장된 앵커.
     * The anchor written for the day, if any.
     *
     * @param day day
     * @return chain key → count and last hash
     */
    public Optional<Map<Long, Link>> stored(LocalDate day) {
        String key = key(day);
        if (!files.exists(key)) {
            return Optional.empty();
        }
        try (InputStream in = files.open(key)) {
            Map<String, Link> read = json.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Link>>() {
                    });
            Map<Long, Link> chains = new TreeMap<>();
            read.forEach((k, v) -> chains.put(Long.parseLong(k), v));
            return Optional.of(chains);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 앵커를 쓴다 (한 번만).
     * Writes the day's anchor. An anchor already written is never replaced.
     *
     * @param day    day
     * @param chains the day's chains
     * @return {@code true} when written now
     */
    public boolean write(LocalDate day, Map<Long, Link> chains) {
        String key = key(day);
        if (files.exists(key)) {
            return false;
        }
        Map<String, Link> out = new TreeMap<>();
        chains.forEach((k, v) -> out.put(String.valueOf(k), v));
        files.put(key, json.writeValueAsString(out).getBytes(StandardCharsets.UTF_8), "application/json");
        return true;
    }

    /**
     * 앵커와 다른 체인들.
     * The chains whose count or last hash differ from the anchor, or that the anchor has and the database lost
     * (a whole day of one school deleted). Chains the database has and the anchor does not are reported too: records
     * were added to a closed day.
     *
     * @param anchor  what was written
     * @param current what the database holds now
     * @return chain keys that differ, sorted
     */
    public static List<Long> differences(Map<Long, Link> anchor, Map<Long, Link> current) {
        TreeMap<Long, Boolean> keys = new TreeMap<>();
        anchor.keySet().forEach(k -> keys.put(k, true));
        current.keySet().forEach(k -> keys.put(k, true));
        List<Long> differ = new ArrayList<>();
        for (Long k : keys.keySet()) {
            if (!java.util.Objects.equals(anchor.get(k), current.get(k))) {
                differ.add(k);
            }
        }
        return differ;
    }

    static String key(LocalDate day) {
        return PREFIX + day + ".json";
    }
}
