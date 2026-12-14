package kh.sms.jobs;

import java.io.Serial;
import java.util.Map;
import kh.sms.shared.error.ErrorCode;

/**
 * 재시도해도 해결되지 않는 작업 실패 (예: 오류가 있는 행).
 * A job failure that a retry cannot fix (e.g. rows with errors). The job becomes FAILED at once, with the
 * catalog code, its message arguments and an optional file (such as the row-by-row error report).
 */
// req: FR-OPS-002, FR-STU-003, API Appendix A.12
public class JobFailure extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient ErrorCode code;
    private final transient Map<String, ?> args;
    private final transient Map<String, ?> summary;
    private final Long fileId;

    /**
     * 생성자.
     * Creates the failure.
     *
     * @param code    catalog code (e.g. {@code IMPORT_ROW_ERRORS})
     * @param args    message arguments (e.g. {@code count})
     * @param summary summary for the user (counts only)
     * @param fileId  file to download (error report) or {@code null}
     */
    public JobFailure(ErrorCode code, Map<String, ?> args, Map<String, ?> summary, Long fileId) {
        super(code.name());
        this.code = code;
        this.args = args == null ? Map.of() : args;
        this.summary = summary;
        this.fileId = fileId;
    }

    /**
     * 생성자 (코드만).
     * Creates a failure with a code only.
     *
     * @param code catalog code
     */
    public JobFailure(ErrorCode code) {
        this(code, Map.of(), null, null);
    }

    /**
     * 오류 목록 코드.
     * The catalog code.
     *
     * @return catalog code
     */
    public ErrorCode code() {
        return code;
    }

    /**
     * 메시지 인자.
     * The message arguments.
     *
     * @return message arguments
     */
    public Map<String, ?> args() {
        return args;
    }

    /**
     * 사용자용 요약 (없으면 {@code null}).
     * The summary for the user.
     *
     * @return summary or {@code null}
     */
    public Map<String, ?> summary() {
        return summary;
    }

    /**
     * 내려받을 파일 ID (없으면 {@code null}).
     * The file to download (such as the error report).
     *
     * @return file ID or {@code null}
     */
    public Long fileId() {
        return fileId;
    }
}
