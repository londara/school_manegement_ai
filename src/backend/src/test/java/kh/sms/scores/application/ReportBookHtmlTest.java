package kh.sms.scores.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import kh.sms.scores.application.ReportBookService.Absences;
import kh.sms.scores.application.ReportBookService.Column;
import kh.sms.scores.application.ReportBookService.Mark;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ReportBookService.SubjectLine;
import kh.sms.scores.application.ResultService.ResultType;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.pdf.ChromiumPdfRenderer;
import kh.sms.shared.pdf.PdfProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 성적표 HTML 과 Chromium PDF 테스트.
 * The report book page: escaping, Khmer digits, a page per student; the real Chromium render of a class of 45
 * (only where {@code APP_PDF_CHROMIUM_PATH} is set: this PC, CI backend job).
 */
// req: FR-RES-004, ADR-009, S5-T06
class ReportBookHtmlTest {

    private static ReportBook book(String name, String comment) {
        List<SubjectLine> subjects = List.of(
                new SubjectLine("1", "ភាសាខ្មែរ", "Khmer", new BigDecimal("50"), new BigDecimal("2"), true,
                        List.of(new Mark(new BigDecimal("42.75"), false))),
                new SubjectLine("2", "រូបវិទ្យា", "Physics", new BigDecimal("50"), BigDecimal.ONE, true,
                        List.of(new Mark(null, true))),
                new SubjectLine("3", "អប់រំកាយ និងកីឡា", "PE", new BigDecimal("50"), BigDecimal.ONE, false,
                        List.of(new Mark(null, false))));
        return new ReportBook("9", ResultType.PERIOD, "5", null, "3", "2026-2027", "1", "អនុវិទ្យាល័យ ព្រែកស្ដី",
                null, "4", "7A", 7, "សុខ ស្រីនិច្ច", "11", "STU-0012", name, null, "F", "2014-03-09",
                List.of(new Column("5", "MONTHLY_TEST", "ខែធ្នូ", "December")), subjects, new BigDecimal("85.50"),
                new BigDecimal("28.50"), new BigDecimal("57.00"), 2, 45, "ល្អបង្គួរ", "Fairly good", "C", true,
                new Absences("2026-12-01", "2026-12-31", 1, 0, 2), comment, "2026-12-09T03:00:00Z",
                "2026-12-09T04:00:00Z");
    }

    @Test
    void valuesAreEscapedAndDigitsAreKhmer() {
        String html = ReportBookHtml.document(List.of(book("ស្ត្រី <b>", "<script>alert('x')</script> & 100%")));
        assertThat(html).doesNotContain("<script>").doesNotContain("<b>")
                .contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; ១០០%")
                .contains("ឈ្មោះសិស្ស៖ ស្ត្រី &lt;b&gt;")
                .contains("៤២.៧៥", "អវត្តមាន", "ចំណាត់ថ្នាក់៖ ២ / ៤៥", "០៩/០៣/២០១៤", "STU-០០១២", "ប្រចាំខែធ្នូ")
                .contains("default-src 'none'");
        // PE is not counted: no coefficient; nothing entered shows a dash
        assertThat(html).contains("<td class=\"n\">—</td>");
        assertThat(ReportBookHtml.document(List.of(book("a", null), book("b", null))).split("<section class=\"book\">"))
                .hasSize(3);
    }

    @Test
    void withoutChromiumThePdfIsUnavailable() {
        ChromiumPdfRenderer none = new ChromiumPdfRenderer(new PdfProperties(null, Duration.ofSeconds(5), 2, false));
        assertThatThrownBy(() -> none.render("<html></html>")).isInstanceOf(ApiException.class)
                .hasMessageContaining("PDF_UNAVAILABLE");
        ChromiumPdfRenderer missing = new ChromiumPdfRenderer(
                new PdfProperties("/no/such/chrome", Duration.ofSeconds(5), 2, false));
        assertThatThrownBy(() -> missing.render("<html></html>")).isInstanceOf(ApiException.class);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "APP_PDF_CHROMIUM_PATH", matches = ".+")
    void chromiumRendersAClassOf45WellWithinTheJobLimit() throws Exception {
        ChromiumPdfRenderer chromium = new ChromiumPdfRenderer(new PdfProperties(System.getenv("APP_PDF_CHROMIUM_PATH"),
                Duration.ofSeconds(60), 2, "true".equals(System.getenv("APP_PDF_NO_SANDBOX"))));
        List<ReportBook> klass = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            klass.add(book("សិស្ស ស្ត្រី " + i, "សិស្សខិតខំប្រឹងប្រែង ត្រូវយកចិត្តទុកដាក់លើមុខវិជ្ជាវិទ្យាសាស្ត្រ។"));
        }
        String html = ReportBookHtml.document(klass);
        Files.writeString(Path.of("target", "report-book-class45.html"), html, StandardCharsets.UTF_8);
        long start = System.nanoTime();
        byte[] pdf = chromium.render(html);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(millis).isLessThan(30_000);
        Path out = Path.of("target", "report-book-class45.pdf");
        Files.write(out, pdf);
        System.out.println("class of 45: " + millis + " ms, " + pdf.length + " bytes -> " + out.toAbsolutePath());
    }
}
