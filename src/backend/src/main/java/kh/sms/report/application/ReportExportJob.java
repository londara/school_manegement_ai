package kh.sms.report.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.jobs.FileService;
import kh.sms.jobs.FileService.StoredFile;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobFailure;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobQueue;
import kh.sms.jobs.JobResult;
import kh.sms.report.application.ReportService.ExportScope;
import kh.sms.report.application.ReportService.GradeRow;
import kh.sms.report.application.ReportService.SchoolReport;
import kh.sms.report.application.ReportService.Totals;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.pdf.PdfRenderer;
import kh.sms.shared.web.Cursor;
import kh.sms.shared.web.PageResponse;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 학적·중도탈락 보고서 내보내기 (Excel / PDF, 작업).
 * Exports the enrollment or dropout report of an area to Excel or PDF, as a job (API-RPT-06).
 *
 * <p><b>Plain layout until EXT-010 arrives</b> (S7-T08, BR-062): the columns of DB design §6 — per school and grade
 * total / female students, repeaters, dropouts, ID Poor, disability, transfers in / out and classes — with a total
 * row per school and one for the area, the year and "data as of". When the district office form samples arrive the
 * layout is replaced; the data and the request stay the same.
 *
 * <p>The request is checked with the caller's rights ({@link ReportService#exportScope}); the job then reads the
 * nightly summary a page of 200 schools at a time with system scope, so a national export of 10,000 schools never
 * holds more than one page and the Excel file is streamed (POI {@link SXSSFWorkbook}, 100 rows in memory). A PDF is
 * for areas of at most {@value #PDF_MAX_SCHOOLS} schools (one district, a small province); bigger areas use Excel.
 * The file is the requester's own and is downloaded through a 15-minute link (ADR-004 #8).
 */
// req: API-RPT-06, FR-RPT-002, BR-060, BR-061, BR-062 (plain layout until EXT-010), S7-T08
@Service
public class ReportExportJob implements JobHandler {

    static final String TYPE = "REPORT_EXPORT";
    /** Most schools in one PDF export. */
    public static final int PDF_MAX_SCHOOLS = 300;
    private static final int PAGE = 200;
    private static final ZoneId CAMBODIA = ZoneId.of("Asia/Phnom_Penh");
    private static final DateTimeFormatter AS_OF = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm");

    /**
     * 내보낼 수 있는 두 보고서 (재적 / 중도탈락).
     * The two reports that can be exported.
     */
    public enum Report {
        /** Enrollment report (API-RPT-05). */
        ENROLLMENT,
        /** Dropout report (API-RPT-07): schools and grades with dropouts. */
        DROPOUTS
    }

    /**
     * 파일 형식 (엑셀 / PDF).
     * File formats.
     */
    public enum Format {
        /** Excel workbook. */
        XLSX,
        /** PDF (A4 landscape). */
        PDF
    }

    /**
     * 작업 입력.
     * Job payload.
     *
     * @param report         report
     * @param format         file format
     * @param level          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param areaId         the area ({@code null}: national)
     * @param academicYearId year
     */
    public record Payload(Report report, Format format, String level, Long areaId, long academicYearId) {
    }

    /**
     * 대기열에 넣은 작업.
     * The queued job.
     *
     * @param jobId job
     */
    public record Queued(String jobId) {
    }

    /** One count column: Khmer and English heading and the value of a row. */
    private record Measure(String kh, String en, java.util.function.ToIntFunction<Totals> value) {
    }

    private static final List<Measure> MEASURES = List.of(
            new Measure("សិស្សសរុប", "Students", Totals::studentsTotal),
            new Measure("សិស្សស្រី", "Female", Totals::studentsFemale),
            new Measure("ត្រួតថ្នាក់", "Repeaters", Totals::repeatersTotal),
            new Measure("ត្រួតថ្នាក់ស្រី", "Repeaters F", Totals::repeatersFemale),
            new Measure("បោះបង់ការសិក្សា", "Dropouts", Totals::dropoutsTotal),
            new Measure("បោះបង់ស្រី", "Dropouts F", Totals::dropoutsFemale),
            new Measure("ប័ណ្ណក្រីក្រ", "ID Poor", Totals::idPoorTotal),
            new Measure("ប័ណ្ណក្រីក្រស្រី", "ID Poor F", Totals::idPoorFemale),
            new Measure("ពិការភាព", "Disability", Totals::disabilityTotal),
            new Measure("ពិការភាពស្រី", "Disability F", Totals::disabilityFemale),
            new Measure("ផ្ទេរចូល", "Transferred in", Totals::transferredIn),
            new Measure("ផ្ទេរចេញ", "Transferred out", Totals::transferredOut),
            new Measure("ថ្នាក់រៀន", "Classes", Totals::classes));

    private final ReportService reports;
    private final JdbcClient jdbc;
    private final JobQueue jobs;
    private final FileService files;
    private final PdfRenderer renderer;
    private final TransactionTemplate readOnly;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param reports      report reads
     * @param jdbc         JDBC client (area and year names)
     * @param jobs         job queue
     * @param files        file storage
     * @param renderer     HTML → PDF
     * @param transactions transaction manager
     */
    public ReportExportJob(ReportService reports, JdbcClient jdbc, JobQueue jobs, FileService files,
            PdfRenderer renderer, PlatformTransactionManager transactions) {
        this.reports = reports;
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.files = files;
        this.renderer = renderer;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /**
     * 내보내기 요청 (사용자 권한으로 확인 후 작업 등록).
     * Requests an export: checks it like the report (permission, area in scope, year), refuses a PDF of more than
     * {@value #PDF_MAX_SCHOOLS} schools, and queues the job for the caller.
     *
     * @param reportCode     {@code enrollment} or {@code dropouts}
     * @param format         {@code XLSX} or {@code PDF}
     * @param scope          SCHOOL, DISTRICT, PROVINCE or NATIONAL
     * @param id             the area ({@code null} for NATIONAL)
     * @param academicYearId year ({@code null}: current)
     * @return the job
     */
    // req: API-RPT-06, FR-RPT-002
    public Queued request(String reportCode, String format, String scope, Long id, Long academicYearId) {
        Report report = switch (reportCode == null ? "" : reportCode) {
            case "enrollment" -> Report.ENROLLMENT;
            case "dropouts" -> Report.DROPOUTS;
            default -> throw new ApiException(ErrorCode.NOT_FOUND);
        };
        Format fmt;
        try {
            fmt = Format.valueOf(format == null ? "XLSX" : format.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException bad) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("format", FieldErrorCode.INVALID_VALUE)), Map.of());
        }
        ExportScope checked = reports.exportScope(scope, id, academicYearId, report == Report.DROPOUTS);
        if (fmt == Format.PDF && checked.schools() > PDF_MAX_SCHOOLS) {
            throw new ApiException(ErrorCode.REPORT_TOO_LARGE_FOR_PDF, Map.of("max", PDF_MAX_SCHOOLS));
        }
        Long school = "SCHOOL".equals(checked.level()) ? checked.areaId() : null;
        long jobId = jobs.enqueue(TYPE, school, new Payload(report, fmt, checked.level(), checked.areaId(),
                checked.academicYearId()));
        return new Queued(String.valueOf(jobId));
    }

    // ---------------------------------------------------------------------------------------------
    // Job
    // ---------------------------------------------------------------------------------------------

    /** The whole report: its title lines and every school. */
    record Document(String titleKh, String titleEn, String areaKh, String areaEn, String yearName, String dataAsOf,
            List<SchoolReport> schools) {
    }

    @Override
    public JobResult run(JobContext context) {
        Payload p = context.payload(Payload.class);
        boolean dropouts = p.report() == Report.DROPOUTS;
        ExportScope scope = new ExportScope(p.level(), p.areaId(), p.academicYearId(), 0);
        if (p.format() == Format.XLSX) {
            return store(context, p, streamXlsx(context, p, scope, dropouts));
        }
        List<SchoolReport> schools = new ArrayList<>();
        long after = 0;
        while (true) {
            PageResponse<SchoolReport> page = reports.exportPage(scope, after, PAGE, dropouts);
            schools.addAll(page.items());
            if (!page.page().hasMore()) {
                break;
            }
            after = Cursor.decode(page.page().nextCursor());
            context.progress(Math.min(60, 5 + schools.size() / 200), "READ");
        }
        if (p.format() == Format.PDF && schools.size() > PDF_MAX_SCHOOLS) {
            // the area grew between the request and the job (a refresh): still refuse rather than make a huge PDF
            throw new JobFailure(ErrorCode.REPORT_TOO_LARGE_FOR_PDF, Map.of("max", PDF_MAX_SCHOOLS), Map.of(), null);
        }
        String asOf = schools.stream().map(SchoolReport::dataAsOf).filter(java.util.Objects::nonNull)
                .min(String::compareTo).orElse(null);
        Document doc = readOnly.execute(s -> document(p, schools, asOf));
        context.progress(70, "WRITE");
        return store(context, p, new Written(renderer.render(html(doc)), doc.yearName(), schools.size()));
    }

    /** A finished file: its bytes, the year's name (for the file name) and how many schools it holds. */
    private record Written(byte[] content, String yearName, int schools) {
    }

    /**
     * 엑셀을 페이지 단위로 쓴다 (CX-3-02).
     * Writes the Excel file page by page: a national export never holds every school in memory, only one page and
     * the running grand total (SXSSF keeps 100 rows; the rest goes to a compressed temporary file).
     */
    // req: API-RPT-06, CX-3-02 (release review)
    private Written streamXlsx(JobContext context, Payload p, ExportScope scope, boolean dropouts) {
        String asOf = reports.exportDataAsOf(scope, dropouts);
        Document head = readOnly.execute(s -> document(p, List.of(), asOf));
        try (XlsxReport book = new XlsxReport(head)) {
            long after = 0;
            int count = 0;
            while (true) {
                PageResponse<SchoolReport> page = reports.exportPage(scope, after, PAGE, dropouts);
                for (SchoolReport school : page.items()) {
                    book.add(school);
                }
                count += page.items().size();
                if (!page.page().hasMore()) {
                    break;
                }
                after = Cursor.decode(page.page().nextCursor());
                context.progress(Math.min(85, 5 + count / 150), "WRITE");
            }
            return new Written(book.finish(), head.yearName(), count);
        }
    }

    private JobResult store(JobContext context, Payload p, Written written) {
        context.progress(90, "STORE");
        boolean dropouts = p.report() == Report.DROPOUTS;
        byte[] content = written.content();
        String name = (dropouts ? "dropouts" : "enrollment") + "-" + p.level().toLowerCase(java.util.Locale.ROOT)
                + (p.areaId() == null ? "" : "-" + p.areaId()) + "-" + written.yearName()
                + (p.format() == Format.PDF ? ".pdf" : ".xlsx");
        String type = p.format() == Format.PDF ? "application/pdf"
                : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        // stored outside a transaction: FileService records it in a short one of its own (RA-3-02)
        StoredFile file = files.saveGenerated(content, name, type, "EXPORT",
                "SCHOOL".equals(p.level()) ? p.areaId() : null, context.requestedBy());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("schools", written.schools());
        summary.put("format", p.format().name());
        return new JobResult(summary, Long.parseLong(file.id()));
    }

    private Document document(Payload p, List<SchoolReport> schools, String dataAsOf) {
        String[] area = switch (p.level()) {
            case "SCHOOL" -> names("select name_kh, coalesce(name_en, name_kh) from schools where id = ?", p.areaId());
            case "DISTRICT" -> names("select name_kh, coalesce(name_en, name_kh) from districts where id = ?",
                    p.areaId());
            case "PROVINCE" -> names("select name_kh, coalesce(name_en, name_kh) from provinces where id = ?",
                    p.areaId());
            default -> new String[] {"ទូទាំងប្រទេស", "Whole country"};
        };
        String year = jdbc.sql("select name from academic_years where id = ?").param(p.academicYearId())
                .query(String.class).single();
        String asOf = dataAsOf == null ? "" : AS_OF.format(Instant.parse(dataAsOf).atZone(CAMBODIA));
        boolean dropouts = p.report() == Report.DROPOUTS;
        return new Document(dropouts ? "របាយការណ៍សិស្សបោះបង់ការសិក្សា" : "របាយការណ៍ចំនួនសិស្ស",
                dropouts ? "Dropout report" : "Enrollment report", area[0], area[1], year, asOf, schools);
    }

    private String[] names(String sql, Long id) {
        return jdbc.sql(sql).param(id).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional()
                .orElse(new String[] {"", ""});
    }

    // ---------------------------------------------------------------------------------------------
    // Excel
    // ---------------------------------------------------------------------------------------------

    /**
     * 엑셀 문서 (페이지 단위로 쓰기).
     * The workbook, written school by school: title lines, a bilingual header, a row per school and grade, a total
     * row per school and one for the area. Numbers are numbers (sums work in Excel). Only the running grand total
     * is kept; SXSSF keeps 100 rows in memory and writes the rest to a compressed temporary file (CX-3-02).
     */
    // req: API-RPT-06, CX-3-02 (release review)
    static final class XlsxReport implements AutoCloseable {

        private final SXSSFWorkbook book = new SXSSFWorkbook(100);
        private final Sheet sheet;
        private final CellStyle strong;
        private final int[] grand = new int[MEASURES.size()];
        private int r;

        XlsxReport(Document doc) {
            book.setCompressTempFiles(true);
            sheet = book.createSheet(doc.titleEn());
            Font bold = book.createFont();
            bold.setBold(true);
            strong = book.createCellStyle();
            strong.setFont(bold);
            text(sheet.createRow(r++), 0, doc.titleKh() + " / " + doc.titleEn(), strong);
            text(sheet.createRow(r++), 0, doc.areaKh() + " / " + doc.areaEn(), null);
            text(sheet.createRow(r++), 0, "ឆ្នាំសិក្សា / Academic year: " + doc.yearName(), null);
            text(sheet.createRow(r++), 0, "ទិន្នន័យគិតត្រឹម / Data as of: " + doc.dataAsOf(), null);
            r++;
            Row head = sheet.createRow(r++);
            String[] fixed = {"សាលារៀន / School", "លេខកូដ EMIS / EMIS code", "ថ្នាក់ទី / Grade"};
            for (int c = 0; c < fixed.length; c++) {
                text(head, c, fixed[c], strong);
            }
            for (int m = 0; m < MEASURES.size(); m++) {
                text(head, fixed.length + m, MEASURES.get(m).kh() + " / " + MEASURES.get(m).en(), strong);
            }
            sheet.setColumnWidth(0, 40 * 256);
            sheet.setColumnWidth(1, 16 * 256);
        }

        /** Adds a school: its grade rows and its total row. */
        void add(SchoolReport s) {
            for (GradeRow g : s.grades()) {
                Row row = sheet.createRow(r++);
                text(row, 0, s.schoolNameKh(), null);
                text(row, 1, s.emisCode(), null);
                row.createCell(2).setCellValue(g.gradeId());
                counts(row, g.totals(), null);
            }
            Row total = sheet.createRow(r++);
            text(total, 0, s.schoolNameKh(), strong);
            text(total, 1, s.emisCode(), strong);
            text(total, 2, "សរុប / Total", strong);
            counts(total, s.totals(), strong);
            for (int m = 0; m < grand.length; m++) {
                grand[m] += MEASURES.get(m).value().applyAsInt(s.totals());
            }
        }

        /** Writes the grand total and returns the file. */
        byte[] finish() {
            Row row = sheet.createRow(r);
            text(row, 0, "សរុបរួម / Grand total", strong);
            int[] v = grand;
            counts(row, new Totals(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12]),
                    strong);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                book.write(out);
                return out.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            book.dispose();
            try {
                book.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /**
     * 엑셀 문서 (한 번에).
     * The whole workbook from a document in memory; used by the test.
     *
     * @param doc the report
     * @return xlsx bytes
     */
    static byte[] xlsx(Document doc) {
        try (XlsxReport book = new XlsxReport(doc)) {
            doc.schools().forEach(book::add);
            return book.finish();
        }
    }

    private static void text(Row row, int column, String value, CellStyle style) {
        var cell = row.createCell(column);
        cell.setCellValue(value == null ? "" : value);
        if (style != null) {
            cell.setCellStyle(style);
        }
    }

    private static void counts(Row row, Totals totals, CellStyle style) {
        for (int m = 0; m < MEASURES.size(); m++) {
            var cell = row.createCell(3 + m);
            cell.setCellValue(MEASURES.get(m).value().applyAsInt(totals));
            if (style != null) {
                cell.setCellStyle(style);
            }
        }
    }

    private static Totals sum(List<GradeRow> rows) {
        int[] v = new int[MEASURES.size()];
        for (GradeRow g : rows) {
            for (int m = 0; m < v.length; m++) {
                v[m] += MEASURES.get(m).value().applyAsInt(g.totals());
            }
        }
        return new Totals(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12]);
    }

    // ---------------------------------------------------------------------------------------------
    // PDF
    // ---------------------------------------------------------------------------------------------

    private static final String HEAD = """
            <!DOCTYPE html>
            <html lang="km"><head><meta charset="utf-8"/>
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'"/>
            <title>Report</title>
            <style>
             @page { size: A4 landscape; margin: 10mm; }
             body { font-family: 'Khmer OS Battambang', 'KhmerOSbattambang', serif; font-size: 8.5pt; margin: 0; }
             h1 { font-family: 'Khmer OS Muol Light', 'KhmerOSmuollight', serif; font-size: 12pt; text-align: center;
                  font-weight: normal; margin: 0 0 2mm; }
             .info { text-align: center; margin-bottom: 3mm; }
             .info span { margin: 0 4mm; }
             table { width: 100%; border-collapse: collapse; }
             thead { display: table-header-group; }
             tr { page-break-inside: avoid; }
             td, th { border: 1px solid #000; padding: 1mm 1.2mm; }
             th { font-weight: normal; background: #eee; }
             .n { text-align: right; white-space: nowrap; }
             .total td { font-weight: bold; background: #f5f5f5; }
            </style></head><body>
            """;

    /**
     * PDF 용 HTML (모든 값 이스케이프, 크메르 숫자).
     * The PDF page: every value escaped, Khmer digits, no scripts, nothing loaded from outside.
     *
     * @param doc the report
     * @return the HTML document
     */
    static String html(Document doc) {
        StringBuilder h = new StringBuilder(HEAD);
        h.append("<h1>").append(esc(doc.titleKh())).append("</h1><div class=\"info\"><span>")
                .append(esc(doc.areaKh())).append("</span><span>ឆ្នាំសិក្សា ").append(num(esc(doc.yearName())))
                .append("</span><span>ទិន្នន័យគិតត្រឹម ").append(num(esc(doc.dataAsOf()))).append("</span></div>");
        h.append("<table><thead><tr><th>សាលារៀន</th><th>EMIS</th><th>ថ្នាក់ទី</th>");
        for (Measure m : MEASURES) {
            h.append("<th>").append(esc(m.kh())).append("</th>");
        }
        h.append("</tr></thead><tbody>");
        List<GradeRow> all = new ArrayList<>();
        for (SchoolReport s : doc.schools()) {
            for (GradeRow g : s.grades()) {
                h.append("<tr><td>").append(esc(s.schoolNameKh())).append("</td><td>").append(esc(s.emisCode()))
                        .append("</td><td class=\"n\">").append(num(String.valueOf(g.gradeId()))).append("</td>");
                cells(h, g.totals());
                h.append("</tr>");
            }
            h.append("<tr class=\"total\"><td>").append(esc(s.schoolNameKh())).append("</td><td>")
                    .append(esc(s.emisCode())).append("</td><td>សរុប</td>");
            cells(h, s.totals());
            h.append("</tr>");
            all.add(new GradeRow(0, s.totals()));
        }
        h.append("<tr class=\"total\"><td colspan=\"3\">សរុបរួម</td>");
        cells(h, sum(all));
        return h.append("</tr></tbody></table></body></html>").toString();
    }

    private static void cells(StringBuilder h, Totals totals) {
        for (Measure m : MEASURES) {
            h.append("<td class=\"n\">").append(num(String.valueOf(m.value().applyAsInt(totals)))).append("</td>");
        }
    }

    private static String num(String text) {
        return KhmerDigits.toKhmer(text);
    }

    /**
     * HTML 이스케이프.
     * Escapes text for HTML.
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
