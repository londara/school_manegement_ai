package kh.sms.shared.config;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 학교 시간대 (캄보디아, UTC+7) 기준의 날짜.
 * Dates as schools see them: the server clock is UTC, but "today" for a teacher in Cambodia starts 7 hours
 * earlier. At 06:30 in Phnom Penh it is still the previous day in UTC — attendance would be refused as a
 * future date without this.
 */
// req: FR-ATT-003/004, BR-024, BR-025
public final class SchoolTime {

    /** Cambodia (no daylight saving time). */
    public static final ZoneId ZONE = ZoneId.of("Asia/Phnom_Penh");

    private SchoolTime() {
    }

    /**
     * 캄보디아 기준 오늘.
     * Today's date in Cambodia.
     *
     * @param clock the application clock
     * @return today in Cambodia
     */
    public static LocalDate today(Clock clock) {
        return LocalDate.now(clock.withZone(ZONE));
    }
}
