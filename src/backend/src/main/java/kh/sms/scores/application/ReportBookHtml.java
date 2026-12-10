package kh.sms.scores.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import kh.sms.scores.application.ReportBookService.Column;
import kh.sms.scores.application.ReportBookService.Mark;
import kh.sms.scores.application.ReportBookService.ReportBook;
import kh.sms.scores.application.ReportBookService.SubjectLine;
import kh.sms.shared.i18n.KhmerDigits;

/**
 * 성적표 HTML (PDF 원본, ADR-009).
 * The report book page for the PDF: Khmer, Khmer digits, Khmer OS fonts, A4, one page per student (a class is
 * one document). Every value is HTML-escaped; the page has no scripts and a Content-Security-Policy that blocks
 * every load (fonts are the installed Khmer OS fonts). The layout follows the S5-T03 sample until the official
 * report book is available (S5-T12).
 */
// req: FR-RES-004, ADR-009 #1, S5-T06
final class ReportBookHtml {

    private ReportBookHtml() {
    }

    private static final String HEAD = """
            <!DOCTYPE html>
            <html lang="km"><head><meta charset="utf-8"/>
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'"/>
            <title>Report book</title>
            <style>
             @page { size: A4; margin: 14mm; }
             body { font-family: 'Khmer OS Battambang', 'KhmerOSbattambang', serif; font-size: 11pt; margin: 0; }
             .book { page-break-after: always; }
             .book:last-child { page-break-after: auto; }
             .kingdom { text-align: center; font-family: 'Khmer OS Muol Light', 'KhmerOSmuollight', serif; }
             .school { margin-top: 2mm; }
             h1 { font-family: 'Khmer OS Muol Light', 'KhmerOSmuollight', serif; font-size: 13pt; text-align: center;
                  font-weight: normal; margin: 4mm 0; }
             .info span { margin-right: 6mm; }
             table { width: 100%; border-collapse: collapse; margin-top: 4mm; }
             td, th { border: 1px solid #000; padding: 1.5mm 2mm; }
             th { font-weight: normal; background: #eee; }
             .n { text-align: right; white-space: nowrap; }
             .sum td { border: none; padding: 1mm 0; }
             .sign { display: flex; justify-content: space-between; margin-top: 10mm; text-align: center; }
             .sign div { width: 45%; }
            </style></head><body>
            """;

    /**
     * 성적표 HTML 문서.
     * The HTML document with one page per report book.
     *
     * @param books report books (a class: in class-list order)
     * @return the document
     */
    static String document(List<ReportBook> books) {
        StringBuilder h = new StringBuilder(HEAD);
        for (ReportBook b : books) {
            book(h, b);
        }
        return h.append("</body></html>").toString();
    }

    private static void book(StringBuilder h, ReportBook b) {
        h.append("<section class=\"book\">");
        h.append("<div class=\"kingdom\">ព្រះរាជាណាចក្រកម្ពុជា<br/>ជាតិ សាសនា ព្រះមហាក្សត្រ</div>");
        h.append("<div class=\"school\">").append(esc(b.schoolNameKh())).append("</div>");
        h.append("<h1>សៀវភៅតាមដានការសិក្សា ").append(esc(title(b))).append("</h1>");
        h.append("<div class=\"info\">")
                .append("<span>ឈ្មោះសិស្ស៖ ").append(esc(b.nameKh())).append("</span>")
                .append("<span>ភេទ៖ ").append("F".equals(b.gender()) ? "ស្រី" : "ប្រុស").append("</span>")
                .append(b.dateOfBirth() == null ? "" : "<span>ថ្ងៃខែឆ្នាំកំណើត៖ " + num(khmerDate(b.dateOfBirth()))
                        + "</span>")
                .append("<br/><span>ថ្នាក់ទី៖ ").append(esc(num(b.className()))).append("</span>")
                .append("<span>ឆ្នាំសិក្សា៖ ").append(esc(num(b.academicYear()))).append("</span>")
                .append("<span>អត្តលេខ៖ ").append(esc(num(b.studentCode()))).append("</span>")
                .append("</div>");

        h.append("<table><tr><th>មុខវិជ្ជា</th><th>ពិន្ទុអតិបរមា</th><th>មេគុណ</th>");
        for (Column c : b.columns()) {
            h.append("<th>").append(esc(c.nameKh())).append("</th>");
        }
        h.append("</tr>");
        for (SubjectLine s : b.subjects()) {
            h.append("<tr><td>").append(esc(s.nameKh())).append("</td><td class=\"n\">").append(num(s.maxScore()))
                    .append("</td><td class=\"n\">").append(s.counted() ? num(s.coefficient()) : "—").append("</td>");
            for (Mark m : s.marks()) {
                h.append("<td class=\"n\">")
                        .append(m.absent() ? "អវត្តមាន" : m.score() == null ? "—" : num(m.score())).append("</td>");
            }
            h.append("</tr>");
        }
        h.append("</table>");

        h.append("<table class=\"sum\">")
                .append(row("ពិន្ទុសរុប", fixed(b.total())))
                .append(row("មធ្យមភាគ", fixed(b.average()) + " (" + fixed(b.percent()) + "%)"))
                .append(row("ចំណាត់ថ្នាក់", num(String.valueOf(b.rank())) + " / " + num(String.valueOf(b.classSize()))))
                .append(row("និទ្ទេស", b.mentionKh() == null ? "—" : esc(b.mentionKh())))
                .append(row("អវត្តមាន", "មានច្បាប់ " + num(String.valueOf(b.absences().permission()))
                        + " ដង · គ្មានច្បាប់ " + num(String.valueOf(b.absences().noPermission()))
                        + " ដង · យឺត " + num(String.valueOf(b.absences().late())) + " ដង"))
                .append(row("មតិគ្រូបន្ទុកថ្នាក់", b.teacherComment() == null ? "" : esc(num(b.teacherComment()))))
                .append("</table>");

        h.append("<div class=\"sign\"><div>គ្រូបន្ទុកថ្នាក់<br/><br/><br/>")
                .append(b.homeroomTeacher() == null ? "" : esc(b.homeroomTeacher()))
                .append("</div><div>នាយកសាលា</div></div>");
        h.append("</section>");
    }

    private static String title(ReportBook b) {
        return switch (b.resultType()) {
            case PERIOD -> "ប្រចាំ" + (b.columns().isEmpty() ? "" : b.columns().getFirst().nameKh());
            case SEMESTER -> "ប្រចាំឆមាស";
            case YEAR -> "ប្រចាំឆ្នាំសិក្សា " + KhmerDigits.toKhmer(b.academicYear());
        };
    }

    private static String row(String label, String value) {
        return "<tr><td>" + label + "៖ " + value + "</td></tr>";
    }

    /** yyyy-MM-dd → dd/MM/yyyy. */
    private static String khmerDate(String iso) {
        String[] p = iso.split("-");
        return p.length == 3 ? p[2] + "/" + p[1] + "/" + p[0] : iso;
    }

    /**
     * 결과 수치 (소수 2자리 고정).
     * A result figure (total, average, percent) always with 2 decimals, as on the screen: 5.00 → ៥.០០.
     */
    private static String fixed(BigDecimal value) {
        return value == null ? "—" : num(value.setScale(2, RoundingMode.HALF_UP).toPlainString());
    }

    /** A score, maximum or coefficient as entered, without trailing zeros (7.50 → ៧.៥). */
    private static String num(BigDecimal value) {
        return value == null ? "—" : num(value.stripTrailingZeros().toPlainString());
    }

    /** Western digits → Khmer digits (the text is already escaped or has no markup). */
    private static String num(String text) {
        return KhmerDigits.toKhmer(text);
    }

    /**
     * HTML 이스케이프.
     * Escapes text for HTML content and attribute values.
     *
     * @param text text or {@code null}
     * @return escaped text ("" for null)
     */
    static String esc(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(ch);
            }
        }
        return out.toString();
    }
}
