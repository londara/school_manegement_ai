package kh.sms.scores.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import kh.sms.scores.domain.OfficialSheetComparison.Difference;
import kh.sms.scores.domain.OfficialSheetComparison.Result;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * 공식 성적표 정답 대조 (S5-T12).
 * Known answers from real, hand-calculated score sheets: every case folder under
 * {@code src/test/resources/official-sheets/} is compared with the system's calculation. A case passes when every
 * difference has a PM decision in its {@code decisions.csv}; the report of each case is written to
 * {@code target/official-sheets/<case>.md}. With no case yet (the PM's sheet has not arrived) the test is skipped
 * with that reason. The made-up example ({@code official-sheets-example}) proves the comparison itself.
 */
// req: S5-T12, S4-T10, EXT-001, EXT-002, FR-RES-001
class OfficialSheetTest {

    private static final Path CASES = Path.of("src/test/resources/official-sheets");
    private static final Path EXAMPLE = Path.of("src/test/resources/official-sheets-example/sample");
    private static final Path REPORTS = Path.of("target/official-sheets");

    @TestFactory
    Stream<DynamicTest> everyOfficialSheetMatchesOrIsDecided() throws IOException {
        List<Path> cases = Files.isDirectory(CASES)
                ? Files.list(CASES).filter(Files::isDirectory).sorted().toList() : List.of();
        Assumptions.assumeFalse(cases.isEmpty(),
                "no official score sheet yet (S5-T12 waits for the PM: sheet, EXT-001 curriculum, EXT-002 mentions)");
        return cases.stream().map(folder -> DynamicTest.dynamicTest(folder.getFileName().toString(), () -> {
            Result result = OfficialSheetComparison.compare(folder);
            String report = write(result);
            assertThat(result.compared()).as("values compared").isPositive();
            assertThat(result.open()).as("open differences — see target/official-sheets/%s.md%n%s", result.name(),
                    report).isZero();
        }));
    }

    @Test
    void theComparisonFindsEveryDifferenceAndKeepsDecidedOnesApart() throws IOException {
        Result result = OfficialSheetComparison.compare(EXAMPLE);
        String report = write(result);

        // 3 students × 5 figures; Khmer digits (២) and 45.00 vs 45 count as the same value
        assertThat(result.students()).isEqualTo(3);
        assertThat(result.compared()).isEqualTo(15);
        assertThat(result.differences()).extracting(Difference::student, Difference::field, Difference::official,
                        Difference::system)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("S2", "average", "20.5", "20.00"),
                        org.assertj.core.groups.Tuple.tuple("S3", "mention", "ល្អ", "ល្អណាស់"));
        assertThat(result.open()).isEqualTo(1);
        assertThat(report).contains("15 values compared, 2 differences (1 open, 1 decided)")
                .contains("| S2 | average | 20.5 | 20.00 | **open** |");
    }

    @Test
    void anIncompleteSheetIsReportedNotGuessed() throws IOException {
        Path folder = Files.createTempDirectory("sheet");
        for (String f : List.of("case.properties", "subjects.csv", "mentions.csv")) {
            Files.copy(EXAMPLE.resolve(f), folder.resolve(f));
        }
        Files.writeString(folder.resolve("sheet.csv"),
                "student,KHM,MATH,SCI,PE,average\nS1,40,,45,30,39\n", StandardCharsets.UTF_8);
        Result result = OfficialSheetComparison.compare(folder);
        assertThat(result.differences()).singleElement()
                .satisfies(d -> assertThat(d.system()).contains("MATH"));
    }

    private static String write(Result result) throws IOException {
        Files.createDirectories(REPORTS);
        String report = OfficialSheetComparison.report(result);
        Files.writeString(REPORTS.resolve(result.name() + ".md"), report, StandardCharsets.UTF_8);
        return report;
    }
}
