package kh.sms.scores.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import kh.sms.scores.domain.OfficialSheetComparison.Result;
import kh.sms.scores.domain.ResultCalculator.Figures;
import kh.sms.scores.domain.ResultCalculator.Settings;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * 합성 정답표 대조 (S7-T13).
 * Known answers from SYNTHETIC score sheets (not official ministry documents): each folder under
 * {@code src/test/resources/known-answer-sheets/} was made by {@code src/infra/testdata/known-answers.mjs}, which
 * calculates with exact fractions and shares no code with {@link ResultCalculator}. Every value must match: unlike
 * the official sheets, a synthetic sheet may not carry PM decisions. The official sheet (OfficialSheetTest) is still
 * needed before G3.
 */
// req: S7-T13, S5-T12, FR-RES-001, BR-035..037
class KnownAnswerSheetTest {

    private static final Path SHEETS = Path.of("src/test/resources/known-answer-sheets");

    @TestFactory
    Stream<DynamicTest> everySyntheticSheetMatchesExactly() throws IOException {
        List<Path> cases;
        try (Stream<Path> list = Files.list(SHEETS)) {
            cases = list.filter(Files::isDirectory).sorted().toList();
        }
        assertThat(cases).as("synthetic sheets in %s", SHEETS).hasSizeGreaterThanOrEqualTo(3);
        return cases.stream().map(folder -> DynamicTest.dynamicTest(folder.getFileName().toString(), () -> {
            assertThat(folder.resolve("decisions.csv")).as("a synthetic sheet has no PM decisions").doesNotExist();
            assertThat(Files.readString(folder.resolve("case.properties")))
                    .contains("SYNTHETIC KNOWN-ANSWER SHEET, NOT AN OFFICIAL MINISTRY DOCUMENT");
            Result result = OfficialSheetComparison.compare(folder);
            assertThat(result.compared()).as("values compared").isEqualTo(result.students() * 5);
            assertThat(result.differences()).as("differences in %s", result.name()).isEmpty();
        }));
    }

    @Test
    void semesterAndYearChainRoundsOnlyAtEachPublishedStep() {
        ResultCalculator calc = new ResultCalculator(Settings.defaults());
        // semester 1: monthly 7.13, 8.67, 6.50 → 22.30 ÷ 3 = 7.4333…; (7.4333… + exam 7.80) ÷ 2 = 7.6166… → 7.62
        Figures s1 = calc.semester(1, List.of(fig("7.13"), fig("8.67"), fig("6.50")), fig("7.80"));
        assertThat(s1.average()).isEqualByComparingTo("7.62");
        // semester 2: monthly 8.40, 8.50 → 8.45; (8.45 + exam 8.45) ÷ 2 = 8.45
        Figures s2 = calc.semester(1, List.of(fig("8.40"), fig("8.50")), fig("8.45"));
        assertThat(s2.average()).isEqualByComparingTo("8.45");
        // year: (7.62 + 8.45) ÷ 2 = 8.035 → 8.04 (half up on the published semester figures)
        assertThat(calc.year(1, s1, s2).average()).isEqualByComparingTo("8.04");
    }

    private static Figures fig(String v) {
        BigDecimal d = new BigDecimal(v);
        return new Figures(1, d, d, d);
    }
}
