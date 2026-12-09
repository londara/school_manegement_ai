package kh.sms.shared.db;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 데이터베이스가 저장하는 정밀도(마이크로초)의 현재 시각.
 * "Now" as the database stores it: truncated to microseconds.
 *
 * <p>Java clocks tick in 100 ns (Windows) or 1 ns steps, PostgreSQL keeps microseconds and rounds. A time written
 * as 12:00:00.0602375 is stored as .060238, later than the moment it was taken, so a query a few hundred
 * nanoseconds later ("due now?") did not see it (S4-T11: jobs left QUEUED). Every time the code writes and later
 * compares goes through here (RA-4-05).
 */
// req: RA-4-05, S4-T11
public final class DbTime {

    private DbTime() {
    }

    /**
     * 현재 시각 (마이크로초 절사).
     * The clock's current instant, truncated to microseconds.
     *
     * @param clock clock
     * @return now, as the database will store it
     */
    public static Instant now(Clock clock) {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * JDBC 매개변수용 현재 시각.
     * The clock's current instant as a JDBC parameter, truncated to microseconds.
     *
     * @param clock clock
     * @return now, as the database will store it
     */
    public static Timestamp timestamp(Clock clock) {
        return Timestamp.from(now(clock));
    }
}
