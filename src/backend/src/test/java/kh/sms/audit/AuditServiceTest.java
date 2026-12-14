package kh.sms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import kh.sms.shared.db.SystemScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 감사 로그 테스트: 같은 트랜잭션 의무, 해시 체인, 변조 탐지.
 * Audit log: must run inside a transaction, hash chain, tamper detection (ADR-005, TC-010-01).
 */
// req: FR-OPS-001, BR-056, NFR-OPS-AUDIT, ADR-005, TM-013
@SpringBootTest
@ActiveProfiles("test")
class AuditServiceTest {

    @Autowired
    private AuditService audit;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private AuditChainJob chainCheck;

    @Test
    void mustRunInsideTheBusinessTransaction() {
        assertThatThrownBy(() -> audit.record(AuditEntry.of("UPDATE", "scores", 1L, 1L, null, Map.of("score", 1))))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void chainLinksRecordsAndDetectsTampering() {
        long school = 900_000L + (long) (Math.random() * 99_999);
        tx.executeWithoutResult(s -> {
            audit.record(AuditEntry.of("UPDATE", "scores", 10L, school, Map.of("score", 40), Map.of("score", 42.5)));
            audit.record(new AuditEntry("UNLOCK", "assessment_periods", 3L, school, Map.of("locked", true),
                    Map.of("locked", false), "teacher corrected a typo"));
        });
        LocalDate today = LocalDate.now(AuditService.CHAIN_ZONE);
        assertThat(audit.verifyDay(today, school)).isEmpty();

        var rows = jdbc.sql("select prev_hash, hash from audit_logs where school_id = ? order by id")
                .param(school).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)[0]).isNull();
        assertThat(rows.get(1)[0]).isEqualTo(rows.get(0)[1]);

        // an attacker edits a stored value (possible only for a database superuser, not the app role)
        jdbc.sql("update audit_logs set new_data = '{\"score\":50}' where school_id = ? and table_name = 'scores'")
                .param(school).update();
        assertThat(audit.verifyDay(today, school)).hasSize(1);

        // SEC-06: the nightly check finds it among all chains of the day
        AuditChainJob.Outcome outcome = SystemScope.run(() -> chainCheck.check(today));
        assertThat(outcome.chains()).isGreaterThanOrEqualTo(1);
        assertThat(outcome.broken()).containsKey(school);
        assertThat(outcome.broken().get(school)).hasSize(1);
    }

    @Test
    void canonicalJsonSortsKeys() {
        assertThat(audit.canonical(Map.of("b", 2, "a", Map.of("z", 1, "y", 2))))
                .isEqualTo("{\"a\":{\"y\":2,\"z\":1},\"b\":2}");
        assertThat(audit.canonical(null)).isNull();
    }
}
