package kh.sms.people.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import kh.sms.jobs.ExcelSheets;
import kh.sms.jobs.ExcelSheets.Column;
import kh.sms.jobs.ExcelSheets.DataRow;
import kh.sms.jobs.FileService;
import kh.sms.jobs.JobFailure;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 가져오기 행 검사 도우미: 행별 오류를 사용자 언어로 모으고, 오류가 있으면 보고서 파일과 함께 실패.
 * Row-check helper for imports: collects errors per row in the requester's language and, when any row has an
 * error, saves the report file and fails the job with {@code IMPORT_ROW_ERRORS} (nothing is imported).
 */
// req: FR-STU-003, API Appendix A.12, A.14
final class ImportRows {

    static final Pattern PHONE = Pattern.compile("^[+0-9 ]{6,20}$");

    private final MessageResolver messages;
    private final Locale locale;
    private final Map<Integer, List<String>> errors = new LinkedHashMap<>();

    ImportRows(MessageResolver messages, Locale locale) {
        this.messages = messages;
        this.locale = locale;
    }

    /**
     * 요청자 언어 (users.preferred_language, 기본 km).
     * The requester's language (default Khmer).
     */
    static Locale localeOf(JdbcClient jdbc, Long userId) {
        String language = userId == null ? "km"
                : jdbc.sql("select preferred_language from users where id = ?").param(userId).query(String.class)
                        .optional().orElse("km").trim();
        return Locale.forLanguageTag(language);
    }

    void field(DataRow row, String key, FieldErrorCode code, Map<String, Object> extra) {
        Map<String, Object> args = new LinkedHashMap<>(extra);
        args.put("field", label(key));
        add(row, messages.resolve("fielderror." + code.name(), args, locale));
    }

    void field(DataRow row, String key, FieldErrorCode code) {
        field(row, key, code, Map.of());
    }

    void error(DataRow row, ErrorCode code, Map<String, ?> args) {
        add(row, messages.resolve(code.messageKey(), args, locale));
    }

    private void add(DataRow row, String text) {
        errors.computeIfAbsent(row.number(), n -> new ArrayList<>()).add(text);
    }

    private String label(String key) {
        return messages.resolveOrDefault("field." + key, key, locale);
    }

    boolean hasErrors() {
        return !errors.isEmpty();
    }

    /** Required text no longer than {@code max}; returns the value or {@code null}. */
    String text(DataRow row, String key, boolean required, int max) {
        String value = row.get(key);
        if (value == null) {
            if (required) {
                field(row, key, FieldErrorCode.REQUIRED);
            }
            return null;
        }
        if (value.length() > max) {
            field(row, key, FieldErrorCode.TOO_LONG, Map.of("max", max));
            return null;
        }
        return value;
    }

    /** M / F; also accepts Khmer and English words. */
    String gender(DataRow row, String key, boolean required) {
        String value = row.get(key);
        if (value == null) {
            if (required) {
                field(row, key, FieldErrorCode.REQUIRED);
            }
            return null;
        }
        String v = value.trim().toUpperCase(Locale.ROOT);
        return switch (v) {
            case "M", "MALE", "ប្រុស", "ប" -> "M";
            case "F", "FEMALE", "ស្រី", "ស" -> "F";
            default -> {
                field(row, key, FieldErrorCode.INVALID_VALUE);
                yield null;
            }
        };
    }

    /** A date in the past (or today). */
    LocalDate pastDate(DataRow row, String key, boolean required, LocalDate today) {
        String value = row.get(key);
        if (value == null) {
            if (required) {
                field(row, key, FieldErrorCode.REQUIRED);
            }
            return null;
        }
        LocalDate date = ExcelSheets.date(value);
        if (date == null) {
            field(row, key, FieldErrorCode.INVALID_DATE);
            return null;
        }
        if (date.isAfter(today)) {
            field(row, key, FieldErrorCode.DATE_IN_FUTURE);
            return null;
        }
        return date;
    }

    String phone(DataRow row, String key) {
        String value = row.get(key);
        if (value == null) {
            return null;
        }
        String western = KhmerDigits.toWestern(value);
        if (!PHONE.matcher(western).matches()) {
            field(row, key, FieldErrorCode.INVALID_PHONE);
            return null;
        }
        return western;
    }

    /**
     * 오류가 있으면 보고서를 저장하고 실패.
     * When any row has an error, saves the report (owned by the requester) and fails the job.
     */
    void failIfAny(List<Column> columns, List<DataRow> rows, FileService files, Long schoolId, Long userId,
            String fileName) {
        if (errors.isEmpty()) {
            return;
        }
        byte[] report = ExcelSheets.report(columns, rows, errors,
                messages.resolveOrDefault("import.errorsColumn", "Errors", locale));
        FileService.StoredFile file = files.saveGenerated(report, fileName, kh.sms.jobs.XlsxUploadCheck.XLSX,
                "IMPORT_REPORT", schoolId, userId);
        throw new JobFailure(ErrorCode.IMPORT_ROW_ERRORS, Map.of("count", errors.size()),
                Map.of("rows", rows.size(), "rowsWithErrors", errors.size()), Long.valueOf(file.id()));
    }
}
