package kh.sms.report.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import kh.sms.report.application.ReportService.GradeRow;
import kh.sms.report.application.ReportService.SchoolReport;
import kh.sms.report.application.ReportService.Totals;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/**
 * 엑셀 내보내기 테스트 (페이지 단위 쓰기).
 * The Excel export is written school by school and still ends with the right grand total, also past the 100 rows
 * SXSSF keeps in memory (CX-3-02).
 */
// req: API-RPT-06, CX-3-02 (release review)
class ReportExportXlsxTest {

    private static Totals totals(int students, int female) {
        return new Totals(students, female, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1);
    }

    @Test
    void manySchoolsAreWrittenWithTheirTotalsAndAGrandTotal() throws Exception {
        List<SchoolReport> schools = new ArrayList<>();
        for (int i = 1; i <= 150; i++) {
            List<GradeRow> grades = List.of(new GradeRow(7, totals(10, 4)), new GradeRow(8, totals(20, 9)));
            schools.add(new SchoolReport(String.valueOf(i), "សាលា " + i, "E" + i, "1", grades, totals(30, 13),
                    "2026-12-01T00:00:00Z"));
        }
        ReportExportJob.Document doc = new ReportExportJob.Document("របាយការណ៍", "Enrollment report", "ទូទាំងប្រទេស",
                "Whole country", "2026-2027", "01/12/2026", schools);

        byte[] file = ReportExportJob.xlsx(doc);

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            Sheet sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).endsWith("01/12/2026");
            // 6 title and header rows, then 3 rows per school, then the grand total
            int last = sheet.getLastRowNum();
            assertThat(last).isEqualTo(6 + 150 * 3);
            Row grand = sheet.getRow(last);
            assertThat(grand.getCell(0).getStringCellValue()).contains("Grand total");
            assertThat(grand.getCell(3).getNumericCellValue()).isEqualTo(150 * 30.0);
            assertThat(grand.getCell(4).getNumericCellValue()).isEqualTo(150 * 13.0);
            assertThat(grand.getCell(15).getNumericCellValue()).isEqualTo(150.0);
            Row firstGrade = sheet.getRow(6);
            assertThat(firstGrade.getCell(1).getStringCellValue()).isEqualTo("E1");
            assertThat(firstGrade.getCell(2).getNumericCellValue()).isEqualTo(7.0);
        }
    }
}
