package kh.sms.jobs;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;

/**
 * 엑셀(.xlsx) 업로드 검사.
 * Checks an uploaded Excel file before it is stored: name, real content (an Office Open XML zip, not just
 * the extension), no macros, and limits against zip bombs and path tricks.
 *
 * <p>After these checks the file is virus-scanned ({@link VirusScanner}, ClamAV on servers) before it is stored;
 * an infected file is refused with the same {@code FILE_REJECTED} (S3-T12, RISK-022).
 */
// req: API-JOB-03 (.xlsx only, 10 MB), NFR-SEC-INPUT, A.12 UNSUPPORTED_FILE_TYPE / FILE_REJECTED
public final class XlsxUploadCheck {

    /** Media type of .xlsx files. */
    public static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    static final int MAX_ENTRIES = 10_000;
    static final long MAX_UNCOMPRESSED = 100L * 1024 * 1024;

    private XlsxUploadCheck() {
    }

    /**
     * 파일을 검사한다.
     * Checks the file; throws a catalog error when it is not acceptable.
     *
     * @param fileName original name
     * @param content  bytes
     */
    // req: API-JOB-03
    public static void check(String fileName, byte[] content) {
        if (fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw unsupported();
        }
        if (content.length < 4 || content[0] != 'P' || content[1] != 'K' || content[2] != 3 || content[3] != 4) {
            throw unsupported();
        }
        boolean contentTypes = false;
        boolean workbook = false;
        int entries = 0;
        long total = 0;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (++entries > MAX_ENTRIES || name.contains("..") || name.startsWith("/") || name.contains("\\")) {
                    throw rejected();
                }
                if (name.equalsIgnoreCase("xl/vbaProject.bin")) {
                    throw rejected();   // macros are never needed for an import template
                }
                contentTypes |= name.equals("[Content_Types].xml");
                workbook |= name.equals("xl/workbook.xml");
                int n;
                while ((n = zip.read(buffer)) > 0) {
                    total += n;
                    if (total > MAX_UNCOMPRESSED) {
                        throw rejected();   // zip bomb
                    }
                }
            }
        } catch (IOException e) {
            throw unsupported();
        }
        if (!contentTypes || !workbook) {
            throw unsupported();
        }
    }

    private static ApiException unsupported() {
        return new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE, Map.of("types", ".xlsx"));
    }

    private static ApiException rejected() {
        return new ApiException(ErrorCode.FILE_REJECTED);
    }
}
