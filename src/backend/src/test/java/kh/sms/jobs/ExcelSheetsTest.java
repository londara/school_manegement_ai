package kh.sms.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/**
 * 엑셀 가져오기 셀 값 테스트.
 * Reading imported cells: the stored number wins over a display format that rounds or adds separators, while codes
 * shown with leading zeros keep them (release review MJ-03).
 */
// req: release review MJ-03, FR-SCO-003, ADR-007
class ExcelSheetsTest {

    private static final List<ExcelSheets.Column> COLUMNS = List.of(
            new ExcelSheets.Column("code", "លេខកូដ", "Code", true),
            new ExcelSheets.Column("score", "ពិន្ទុ", "Score", false));

    /** A sheet made from our template, then filled the way a teacher might: numbers with their own formats. */
    private static byte[] sheet(String format, double score, String codeFormat, double code) throws Exception {
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(ExcelSheets.template("s", COLUMNS, List.of())));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = book.getSheetAt(0);
            Row row = s.createRow(s.getLastRowNum() + 1);
            CellStyle scoreStyle = book.createCellStyle();
            scoreStyle.setDataFormat(book.createDataFormat().getFormat(format));
            CellStyle codeStyle = book.createCellStyle();
            codeStyle.setDataFormat(book.createDataFormat().getFormat(codeFormat));
            row.createCell(0).setCellValue(code);
            row.getCell(0).setCellStyle(codeStyle);
            row.createCell(1).setCellValue(score);
            row.getCell(1).setCellStyle(scoreStyle);
            book.write(out);
            return out.toByteArray();
        }
    }

    private static ExcelSheets.DataRow last(byte[] xlsx) {
        List<ExcelSheets.DataRow> rows = ExcelSheets.read(xlsx, COLUMNS);
        return rows.getLast();
    }

    @Test
    void aRoundingDisplayFormatNeverChangesTheScore() throws Exception {
        // shown as "8", stored 7.5: 7.5 is imported, not 8
        assertThat(last(sheet("0", 7.5, "General", 1)).values()).containsEntry("score", "7.5");
        // shown as "7.3", stored 7.25
        assertThat(last(sheet("0.0", 7.25, "General", 1)).values()).containsEntry("score", "7.25");
        // thousands separator: "1,234" would have been read as 1.234
        assertThat(last(sheet("#,##0", 1234, "General", 1)).values()).containsEntry("score", "1234");
    }

    @Test
    void aFormatThatShowsTheSameNumberIsKept() throws Exception {
        assertThat(last(sheet("0.00", 7.5, "General", 1)).values()).containsEntry("score", "7.50");
        assertThat(last(sheet("General", 42.75, "General", 1)).values()).containsEntry("score", "42.75");
        // a code typed as a number but shown with leading zeros keeps them
        assertThat(last(sheet("General", 9, "00000", 123)).values()).containsEntry("code", "00123");
    }

    // req: release re-review N-03
    @Test
    void aPercentOrCurrencyCellKeepsItsShownTextSoTheRowFailsValidation() throws Exception {
        // 75 typed into a percent cell is stored as 0.75: never import 0.75 as the score
        assertThat(last(sheet("0%", 0.75, "General", 1)).values()).containsEntry("score", "75%");
        assertThat(last(sheet("0.00E+00", 75, "General", 1)).values().get("score")).isNotEqualTo("75");
        assertThat(last(sheet("\"$\"#,##0.00", 7.5, "General", 1)).values().get("score")).startsWith("$");
    }
}
