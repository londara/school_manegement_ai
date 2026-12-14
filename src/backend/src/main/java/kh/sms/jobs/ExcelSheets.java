package kh.sms.jobs;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.i18n.KhmerDigits;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 엑셀 가져오기 공통: 양식 생성, 행 읽기(양식 검사), 오류 보고서.
 * Shared Excel import helpers: build a template, read its rows (checking the header matches the template), and
 * write the error report (the user's rows plus an "Errors" column).
 *
 * <p>Uploads are checked before they reach this class ({@link XlsxUploadCheck}: real xlsx, no macros, size and
 * zip-bomb limits); POI's own zip-ratio guard stays on.
 */
// req: FR-STU-003, API-STU-12/13, API-STF-07, API Appendix A.12
public final class ExcelSheets {

    /** 한 파일의 최대 행 수. Most data rows accepted in one file. */
    public static final int MAX_ROWS = 2000;

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("d/M/uuuu");

    /**
     * 양식 열.
     * A template column.
     *
     * @param key      field key (also the {@code field.<key>} message label)
     * @param labelKh  Khmer heading
     * @param labelEn  English heading
     * @param required must be filled
     */
    public record Column(String key, String labelKh, String labelEn, boolean required) {

        /**
         * 1행에 쓰는 열 제목.
         * The column heading written in row 1.
         *
         * @return the heading written in row 1: Khmer / English, {@code *} when required
         */
        public String heading() {
            return labelKh + " / " + labelEn + (required ? " *" : "");
        }
    }

    /**
     * 읽은 행 (엑셀 행 번호 1부터).
     * A data row with its Excel row number (the header is row 1).
     *
     * @param number Excel row number
     * @param values trimmed text per column key (empty cells absent); dates as ISO {@code yyyy-MM-dd}
     */
    public record DataRow(int number, Map<String, String> values) {

        /**
         * 값.
         * The value of a column, or {@code null}.
         *
         * @param key column key
         * @return value or {@code null}
         */
        public String get(String key) {
            return values.get(key);
        }
    }

    private ExcelSheets() {
    }

    /**
     * 양식 생성 (머리글 고정, 도움말 시트).
     * Builds a template: the heading row (frozen, bold) and a second sheet with help lines.
     *
     * @param sheetName data sheet name
     * @param columns   columns
     * @param help      help lines (Khmer and English)
     * @return xlsx bytes
     */
    // req: API-STU-13
    public static byte[] template(String sheetName, List<Column> columns, List<String> help) {
        return template(sheetName, columns, List.of(), help);
    }

    /**
     * 미리 채운 행이 있는 양식 (예: 학급 학생 목록이 있는 성적 양식).
     * Builds a template with rows already filled in under the heading (e.g. the class's students on a score
     * template); cells are written as text so codes keep their leading zeros.
     *
     * @param sheetName data sheet name
     * @param columns   columns
     * @param rows      values per row, in column order ({@code null} = empty cell)
     * @param help      help lines (Khmer and English)
     * @return xlsx bytes
     */
    // req: API-SCO-05 (template with the students listed)
    public static byte[] template(String sheetName, List<Column> columns, List<List<String>> rows, List<String> help) {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet(sheetName);
            CellStyle bold = book.createCellStyle();
            Font font = book.createFont();
            font.setBold(true);
            bold.setFont(font);
            Row header = sheet.createRow(0);
            for (int i = 0; i < columns.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(columns.get(i).heading());
                cell.setCellStyle(bold);
                sheet.setColumnWidth(i, 28 * 256);
            }
            sheet.createFreezePane(0, 1);
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> values = rows.get(r);
                for (int i = 0; i < values.size() && i < columns.size(); i++) {
                    if (values.get(i) != null) {
                        row.createCell(i).setCellValue(values.get(i));
                    }
                }
            }
            Sheet helpSheet = book.createSheet("Help");
            for (int i = 0; i < help.size(); i++) {
                helpSheet.createRow(i).createCell(0).setCellValue(help.get(i));
            }
            helpSheet.setColumnWidth(0, 120 * 256);
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 첫 시트의 행 읽기. 머리글이 양식과 다르면 IMPORT_TEMPLATE_INVALID.
     * Reads the data rows of the first sheet. Fails with {@code IMPORT_TEMPLATE_INVALID} when the heading row
     * differs from the template or the file has more than {@link #MAX_ROWS} rows. Fully empty rows are skipped.
     *
     * @param xlsx    file content
     * @param columns expected columns
     * @return the rows
     */
    // req: FR-STU-003
    public static List<DataRow> read(byte[] xlsx, List<Column> columns) {
        try (Workbook book = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = book.getSheetAt(0);
            Row header = sheet.getRow(0);
            DataFormatter formatter = new DataFormatter();
            if (header == null) {
                throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
            }
            for (int i = 0; i < columns.size(); i++) {
                String text = formatter.formatCellValue(header.getCell(i)).trim();
                if (!normalize(text).equals(normalize(columns.get(i).heading()))) {
                    throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
                }
            }
            if (sheet.getLastRowNum() > MAX_ROWS) {
                throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
            }
            List<DataRow> rows = new ArrayList<>();
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) {
                    String value = text(row.getCell(i), formatter);
                    if (value != null && !value.isBlank()) {
                        values.put(columns.get(i).key(), value.trim());
                    }
                }
                if (!values.isEmpty()) {
                    rows.add(new DataRow(r + 1, values));
                }
            }
            return rows;
        } catch (IOException | RuntimeException e) {
            if (e instanceof JobFailure failure) {
                throw failure;
            }
            throw new JobFailure(ErrorCode.IMPORT_TEMPLATE_INVALID);
        }
    }

    /**
     * 오류 보고서: 사용자의 모든 행 + 오류 열 (오류 행은 강조).
     * The error report: every row as the user sent it plus an "Errors" column; rows with errors are highlighted.
     *
     * @param columns     columns
     * @param rows        rows that were read
     * @param errors      error texts per Excel row number
     * @param errorsLabel heading of the errors column (user's language)
     * @return xlsx bytes
     */
    // req: FR-STU-003, API Appendix A.12 (row-by-row report)
    public static byte[] report(List<Column> columns, List<DataRow> rows, Map<Integer, List<String>> errors,
            String errorsLabel) {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet("Report");
            CellStyle bold = book.createCellStyle();
            Font font = book.createFont();
            font.setBold(true);
            bold.setFont(font);
            CellStyle bad = book.createCellStyle();
            bad.setFillForegroundColor(IndexedColors.ROSE.getIndex());
            bad.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            bad.setWrapText(true);
            Row header = sheet.createRow(0);
            for (int i = 0; i < columns.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(columns.get(i).heading());
                cell.setCellStyle(bold);
                sheet.setColumnWidth(i, 24 * 256);
            }
            Cell errorHeader = header.createCell(columns.size());
            errorHeader.setCellValue(errorsLabel);
            errorHeader.setCellStyle(bold);
            sheet.setColumnWidth(columns.size(), 70 * 256);
            sheet.createFreezePane(0, 1);
            for (DataRow data : rows) {
                Row row = sheet.createRow(data.number() - 1);
                for (int i = 0; i < columns.size(); i++) {
                    String value = data.get(columns.get(i).key());
                    if (value != null) {
                        row.createCell(i).setCellValue(value);
                    }
                }
                List<String> rowErrors = errors.get(data.number());
                if (rowErrors != null && !rowErrors.isEmpty()) {
                    Cell cell = row.createCell(columns.size());
                    cell.setCellValue(String.join("\n", rowErrors));
                    cell.setCellStyle(bad);
                }
            }
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 날짜 읽기: yyyy-MM-dd 또는 d/M/yyyy, 크메르 숫자 허용.
     * Parses a date written as {@code yyyy-MM-dd} or {@code d/M/yyyy}; Khmer digits are accepted.
     *
     * @param text text
     * @return the date or {@code null} when it is not a valid date
     */
    // req: FR-STU-003, CONST (Khmer digits)
    public static LocalDate date(String text) {
        if (text == null) {
            return null;
        }
        String western = KhmerDigits.toWestern(text.trim());
        try {
            return western.contains("/") ? LocalDate.parse(western, DMY) : LocalDate.parse(western);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return null;
        }
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.getLocalDateTimeCellValue().toLocalDate().toString();
        }
        if (cell.getCellType() == CellType.FORMULA) {
            return null;   // formulas are never trusted as input
        }
        String shown = formatter.formatCellValue(cell);
        if (cell.getCellType() != CellType.NUMERIC) {
            return shown;
        }
        // The display format can round (a cell formatted "0" shows 7.5 as "8") or add separators ("1,234"): use the
        // stored number unless the shown text is the same number (keeps codes like "00123"). Release review MJ-03.
        // Any other format (percent, currency, scientific) changes what the number means: a 75 typed into a percent
        // cell is stored as 0.75. Keep the shown text so the row fails validation instead. Re-review N-03.
        String stored = java.math.BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        String plain = shown.trim().replaceAll("[,\\s\\u00a0\\u202f]", "");
        if (!plain.matches("-?\\d+(\\.\\d+)?")) {
            return shown;
        }
        if (new java.math.BigDecimal(plain).compareTo(new java.math.BigDecimal(stored)) == 0) {
            return plain;   // same number: keep its digits ("00123", "7.50"), drop separators
        }
        return stored;
    }

    private static String normalize(String heading) {
        return heading.replaceAll("\\s+", " ").trim();
    }
}
