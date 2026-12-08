package kh.sms.scores;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.BatchUpdateException;
import java.sql.SQLException;
import kh.sms.scores.application.ScoreService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.UncategorizedDataAccessException;

/**
 * 잠금 트리거 오류 인식 (배치 포함).
 * The locked-period trigger error is recognised however the driver wraps it, also inside a JDBC batch where the
 * server's message is only on the next exception.
 */
// req: BR-034, S4-T09
class LockedByDatabaseTest {

    @Test
    void findsTheTriggerMessageInADirectCause() {
        SQLException server = new SQLException("ERROR: PERIOD_LOCKED: period 7 is locked for school 3", "P0001");
        assertThat(ScoreService.lockedByDatabase(new UncategorizedDataAccessException("update failed", server) { }))
                .isTrue();
    }

    @Test
    void findsItOnTheNextExceptionOfABatch() {
        BatchUpdateException batch = new BatchUpdateException("Batch entry 0 insert into scores ... was aborted",
                new int[0]);
        batch.setNextException(new SQLException("ERROR: PERIOD_LOCKED: period 7 is locked for school 3", "P0001"));
        assertThat(ScoreService.lockedByDatabase(new UncategorizedDataAccessException("batch failed", batch) { }))
                .isTrue();
    }

    @Test
    void otherDatabaseErrorsAreNotALock() {
        BatchUpdateException batch = new BatchUpdateException("Batch entry 0 was aborted", new int[0]);
        batch.setNextException(new SQLException("ERROR: duplicate key value violates unique constraint", "23505"));
        assertThat(ScoreService.lockedByDatabase(new DataIntegrityViolationException("duplicate", batch))).isFalse();
        assertThat(ScoreService.lockedByDatabase(null)).isFalse();
    }

    @Test
    void aCauseLoopEnds() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b");
        a.initCause(b);
        b.initCause(a);
        assertThat(ScoreService.lockedByDatabase(a)).isFalse();
    }
}
