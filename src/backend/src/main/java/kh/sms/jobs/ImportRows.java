package kh.sms.jobs;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import kh.sms.jobs.ExcelSheets.Column;
import kh.sms.jobs.ExcelSheets.DataRow;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 가져오기 행 검사 도우미: 행별 오류를 사용자 언어로 모으고, 오류가 있으면 보고서 파일과 함께 실패.
 * Row-check helper for imports: collects errors per row in the requester's language and, when any row has an
 * error, saves the report file and fails the job with {@code IMPORT_ROW_ERRORS} (nothing is imported).
 */
// req: FR-STU-003, FR-SCO-003, API Appendix A.12, A.14
public final class ImportRows {

    /** Phone numbers: digits, spaces and a leading +, 6–20 characters. */
    public static final Pattern PHONE = Pattern.compile("^[+0-9 ]{6,20}$");

    private final MessageResolver messages;
    private final Locale locale;
    private final Map<Integer, List<String>> errors = new LinkedHashMap<>();

    /**
     * 생성자.
     * Creates the collector for one import.
     *
     * @param messages messages
     * @param locale   requester's language
     */
    public ImportRows(MessageResolver messages, Locale locale) {
        this.messages = messages;
        this.locale = locale;
    }

    /**
     * 가져오기 파일은 요청자 본인의 업로드여야 함.
     * The file to import must be the caller's own upload (purpose IMPORT_UPLOAD).
     *
     * @param jdbc   JDBC client
     * @param fileId uploaded file
     */
    public static void requireOwnUpload(JdbcClient jdbc, long fileId) {
        int n = jdbc.sql("select count(*) from files where id = ? and owner_user_id = ? and purpose = 'IMPORT_UPLOAD'")
                .param(fileId).param(CurrentUsers.require().userId()).query(Integer.class).single();
        if (n == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    List.of(FieldViolation.of("fileId", FieldErrorCode.INVALID_VALUE)), Map.of());
        }
    }

    /**
     * 요청자 언어 (users.preferred_language, 기본 km).
     * The requester's language (default Khmer).
     */
    public static Locale localeOf(JdbcClient jdbc, Long userId) {
        String language = userId == null ? "km"
                : jdbc.sql("select preferred_language from users where id = ?").param(userId).query(String.class)
                        .optional().orElse("km").trim();
        return Locale.forLanguageTag(language);
    }

    /**
     * 행의 필드 오류를 추가한다 (필드 이름을 넣은 {@code fielderror.<code>} 메시지).
     * Adds a field problem of a row ({@code fielderror.<code>} with the field's label).
     */
    public void field(DataRow row, String key, FieldErrorCode code, Map<String, Object> extra) {
        Map<String, Object> args = new LinkedHashMap<>(extra);
        args.put("field", label(key));
        add(row, messages.resolve("fielderror." + code.name(), args, locale));
    }

    /**
     * 행의 필드 오류를 추가한다.
     * Adds a field problem of a row.
     */
    public void field(DataRow row, String key, FieldErrorCode code) {
        field(row, key, code, Map.of());
    }

    /**
     * 행의 오류 목록 오류를 추가한다.
     * Adds a catalog error of a row.
     */
    public void error(DataRow row, ErrorCode code, Map<String, ?> args) {
        add(row, messages.resolve(code.messageKey(), args, locale));
    }

    private void add(DataRow row, String text) {
        errors.computeIfAbsent(row.number(), n -> new ArrayList<>()).add(text);
    }

    private String label(String key) {
        return messages.resolveOrDefault("field." + key, key, locale);
    }

    /**
     * 오류가 있는 행이 있는지.
     * Whether any row has a problem.
     *
     * @return whether any row has a problem
     */
    public boolean hasErrors() {
        return !errors.isEmpty();
    }

    /**
     * {@code max} 자 이하의 텍스트; 값 또는 {@code null} (빠졌거나 너무 길면 오류 추가).
     * Required text no longer than {@code max}; returns the value or {@code null}.
     */
    public String text(DataRow row, String key, boolean required, int max) {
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

    /**
     * 성별 M / F; 크메르어와 영어 단어도 받는다.
     * M / F; also accepts Khmer and English words.
     */
    public String gender(DataRow row, String key, boolean required) {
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

    /**
     * 과거 (또는 오늘) 날짜; 미래 날짜는 오류.
     * A date in the past (or today).
     */
    public LocalDate pastDate(DataRow row, String key, boolean required, LocalDate today) {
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

    /**
     * 선택 전화번호 (크메르 숫자도 받음); 서양 숫자로 바꿔 돌려준다.
     * An optional phone number (Khmer digits accepted).
     */
    public String phone(DataRow row, String key) {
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
    public void failIfAny(List<Column> columns, List<DataRow> rows, FileService files, Long schoolId, Long userId,
            String fileName) {
        if (errors.isEmpty()) {
            return;
        }
        byte[] report = ExcelSheets.report(columns, rows, errors,
                messages.resolveOrDefault("import.errorsColumn", "Errors", locale));
        FileService.StoredFile file = files.saveGenerated(report, fileName, XlsxUploadCheck.XLSX,
                "IMPORT_REPORT", schoolId, userId);
        throw new JobFailure(ErrorCode.IMPORT_ROW_ERRORS, Map.of("count", errors.size()),
                Map.of("rows", rows.size(), "rowsWithErrors", errors.size()), Long.valueOf(file.id()));
    }
}
