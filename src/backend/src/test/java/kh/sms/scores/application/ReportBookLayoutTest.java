package kh.sms.scores.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import kh.sms.scores.application.ReportBookService.Absences;
import kh.sms.scores.application.ReportBookService.Column;
import kh.sms.scores.application.ReportBookService.Mark;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ReportBookService.SubjectLine;
import kh.sms.scores.application.ResultService.ResultType;
import org.junit.jupiter.api.Test;

/**
 * 성적표 배치 점검 (합성, S7-T13).
 * The report book page checked against a SYNTHETIC layout checklist (not the official report book, which the PM has
 * not supplied): student S02 of {@code known-answer-sheets/synthetic-primary-grade4-december}. The checklist follows
 * FR-RES-004 and the S5-T03 sample: national header, school, title with the period, student lines, one row per
 * subject in curriculum order with maximum and coefficient, then total, average with percent, rank / class size,
 * mention, absences, teacher comment and the two signatures. Compare with the official book before G3.
 */
// req: S7-T13, FR-RES-004, ADR-009, S5-T12
class ReportBookLayoutTest {

    private static SubjectLine line(String id, String name, String score, String coefficient, boolean counted) {
        return new SubjectLine(id, name, name, new BigDecimal("10"), new BigDecimal(coefficient), counted,
                List.of(new Mark(new BigDecimal(score), false)));
    }

    /** A student of the synthetic primary sheet: scores KHM, MATH, SCI, SOC, PE, then the sheet's figures. */
    private static ReportBook book(String[] scores, String total, String average, String percent, int rank,
            String mention) {
        List<SubjectLine> subjects = List.of(
                line("1", "ភាសាខ្មែរ", scores[0], "2", true),
                line("2", "គណិតវិទ្យា", scores[1], "2", true),
                line("3", "វិទ្យាសាស្ត្រ", scores[2], "1", true),
                line("4", "សិក្សាសង្គម", scores[3], "1", true),
                line("5", "អប់រំកាយ", scores[4], "1", false));
        return new ReportBook("1", ResultType.PERIOD, "12", null, "3", "2026-2027", "1", "សាលាបឋមសិក្សា សាកល្បង",
                null, "4", "4A", 4, "គ្រូ សាកល្បង", "2", "SYN-0002", "សិស្ស សាកល្បង ២", null, "M", "2017-05-20",
                List.of(new Column("12", "MONTHLY_TEST", "ខែធ្នូ", "December")), subjects, new BigDecimal(total),
                new BigDecimal(average), new BigDecimal(percent), rank, 8, mention, null, null, true,
                new Absences("2026-12-01", "2026-12-31", 1, 2, 3), "ខិតខំបន្ថែមលើសិក្សាសង្គម", null, null);
    }

    /** S02 of the synthetic primary sheet: 14 + 14.5 + 7.5 + 6.75 = 42.75 → 7.13, 71.25 %, rank 4 of 8. */
    private static ReportBook s02() {
        return book(new String[] {"7", "7.25", "7.5", "6.75", "9"}, "42.75", "7.13", "71.25", 4, "ល្អបង្គួរ");
    }

    @Test
    void resultFiguresKeepTwoDecimalsLikeTheScreen() {
        // S04: 10 + 10 + 5 + 5 = 30 → 5.00, 50.00 % (the database may hand back 30 or 5.0: still two decimals)
        String html = ReportBookHtml.document(List.of(
                book(new String[] {"5", "5", "5", "5", "6"}, "30", "5.0", "50.00", 5, "មធ្យម")));
        assertThat(html).contains("ពិន្ទុសរុប៖ ៣០.០០", "មធ្យមភាគ៖ ៥.០០ (៥០.០០%)", "ចំណាត់ថ្នាក់៖ ៥ / ៨")
                // scores, maxima and coefficients stay as entered
                .contains("<td>ភាសាខ្មែរ</td><td class=\"n\">១០</td><td class=\"n\">២</td><td class=\"n\">៥</td>");
    }

    @Test
    void theSyntheticChecklistAppearsInOrderWithTheKnownAnswers() {
        String html = ReportBookHtml.document(List.of(s02()));
        assertThat(html).containsSubsequence(
                "ព្រះរាជាណាចក្រកម្ពុជា", "ជាតិ សាសនា ព្រះមហាក្សត្រ",
                "សាលាបឋមសិក្សា សាកល្បង",
                "សៀវភៅតាមដានការសិក្សា ប្រចាំខែធ្នូ",
                "ឈ្មោះសិស្ស៖ សិស្ស សាកល្បង ២", "ភេទ៖ ប្រុស", "ថ្ងៃខែឆ្នាំកំណើត៖ ២០/០៥/២០១៧",
                "ថ្នាក់ទី៖ ៤A", "ឆ្នាំសិក្សា៖ ២០២៦-២០២៧", "អត្តលេខ៖ SYN-០០០២",
                "<th>មុខវិជ្ជា</th><th>ពិន្ទុអតិបរមា</th><th>មេគុណ</th><th>ខែធ្នូ</th>",
                "<td>ភាសាខ្មែរ</td><td class=\"n\">១០</td><td class=\"n\">២</td><td class=\"n\">៧</td>",
                "<td>គណិតវិទ្យា</td><td class=\"n\">១០</td><td class=\"n\">២</td><td class=\"n\">៧.២៥</td>",
                "<td>វិទ្យាសាស្ត្រ</td><td class=\"n\">១០</td><td class=\"n\">១</td><td class=\"n\">៧.៥</td>",
                "<td>សិក្សាសង្គម</td><td class=\"n\">១០</td><td class=\"n\">១</td><td class=\"n\">៦.៧៥</td>",
                // not counted: no coefficient, the score is still shown
                "<td>អប់រំកាយ</td><td class=\"n\">១០</td><td class=\"n\">—</td><td class=\"n\">៩</td>",
                "ពិន្ទុសរុប៖ ៤២.៧៥",
                "មធ្យមភាគ៖ ៧.១៣ (៧១.២៥%)",
                "ចំណាត់ថ្នាក់៖ ៤ / ៨",
                "និទ្ទេស៖ ល្អបង្គួរ",
                "អវត្តមាន៖ មានច្បាប់ ១ ដង · គ្មានច្បាប់ ២ ដង · យឺត ៣ ដង",
                "មតិគ្រូបន្ទុកថ្នាក់៖ ខិតខំបន្ថែមលើសិក្សាសង្គម",
                "គ្រូបន្ទុកថ្នាក់", "គ្រូ សាកល្បង", "នាយកសាលា");
        // nothing in Western digits leaks into the figures
        assertThat(html).doesNotContain("42.75", "7.13", "71.25");
    }
}
