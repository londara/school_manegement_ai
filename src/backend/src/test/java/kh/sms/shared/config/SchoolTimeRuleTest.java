package kh.sms.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 서버 날짜 사용 금지 규칙 (RA-3-01).
 * Build rule: production code never reads the date or time zone of the server. The server runs in UTC, so
 * {@code LocalDate.now()} is the wrong day for schools between 00:00 and 07:00 in Cambodia (the Sprint 3 bug).
 * Dates come from {@link SchoolTime#today(java.time.Clock)} only.
 */
// req: RA-3-01, BR-024, BR-025
class SchoolTimeRuleTest {

    /** Calls that read the server's date, time or zone. {@code Instant.now(clock)} is fine: an instant has no zone. */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "\\b(LocalDate|LocalDateTime|LocalTime|ZonedDateTime|OffsetDateTime|OffsetTime|Year|YearMonth|MonthDay)"
                    + "\\s*\\.\\s*now\\s*\\(|\\bZoneId\\s*\\.\\s*systemDefault\\s*\\(|\\bTimeZone\\s*\\.\\s*getDefault\\s*\\(");

    /** The one place allowed to call {@code LocalDate.now(clock)}. */
    private static final String ALLOWED = "SchoolTime.java";

    @Test
    void productionCodeNeverReadsTheServerDate() throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (!file.getFileName().toString().equals(ALLOWED)) {
                    found.addAll(violations(file.toString(), Files.readString(file)));
                }
            }
        }
        assertThat(found).as("use SchoolTime.today(clock) instead (RA-3-01)").isEmpty();
    }

    @Test
    void aPlantedCallIsFound() {
        String source = """
                class Planted {
                    LocalDate day() { return LocalDate.now(); }
                    LocalDateTime at(Clock c) { return LocalDateTime .now(c); }
                    ZoneId zone() { return ZoneId.systemDefault(); }
                }
                """;
        assertThat(violations("Planted.java", source))
                .containsExactly("Planted.java:2", "Planted.java:3", "Planted.java:4");
    }

    @Test
    void commentsAndSafeCallsAreIgnored() {
        String source = """
                class Fine {
                    // LocalDate.now() would be the server's day
                    /** never LocalDate.now() here */
                    Instant at(Clock c) { return Instant.now(c); }
                    LocalDate day(Clock c) { return SchoolTime.today(c); }
                }
                """;
        assertThat(violations("Fine.java", source)).isEmpty();
    }

    /** Lines (file:line) that call a forbidden method, skipping comment lines and trailing line comments. */
    static List<String> violations(String name, String source) {
        List<String> found = new ArrayList<>();
        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")) {
                continue;
            }
            int comment = line.indexOf("//");
            String code = comment >= 0 ? line.substring(0, comment) : line;
            if (FORBIDDEN.matcher(code).find()) {
                found.add(name + ":" + (i + 1));
            }
        }
        return found;
    }
}
