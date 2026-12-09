package kh.sms.jobs;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUsers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 파일 서비스: 업로드, 생성 파일 저장, 다운로드 링크.
 * Files: Excel uploads for imports, generated files (error reports, exports) and short-lived download links.
 * Only the owner of a file may read it (also enforced by row-level security on {@code files}).
 */
// req: API-JOB-02/03, FR-OPS-002, FR-STU-003, ADR-002 (amended), ADR-004
@Service
public class FileService {

    private static final Logger LOG = LoggerFactory.getLogger(FileService.class);

    /**
     * 저장된 파일 정보.
     * A stored file.
     *
     * @param id          file ID
     * @param fileName    name shown on download
     * @param contentType media type
     * @param sizeBytes   size
     * @param purpose     IMPORT_UPLOAD / IMPORT_REPORT / EXPORT / TEMPLATE
     * @param createdAt   stored at
     * @param expiresAt   deleted after (may be {@code null})
     */
    public record StoredFile(String id, String fileName, String contentType, long sizeBytes, String purpose,
            Instant createdAt, Instant expiresAt) {
    }

    /**
     * 다운로드 링크.
     * A download link.
     *
     * @param file        the file
     * @param downloadUrl relative URL, works until {@code expiresAt}
     * @param expiresAt   link expiry
     */
    public record DownloadLink(StoredFile file, String downloadUrl, Instant expiresAt) {
    }

    /**
     * 내려받을 내용.
     * Content to send.
     *
     * @param file    the file
     * @param content stream (caller closes)
     */
    public record Download(StoredFile file, InputStream content) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy/MM/dd").withZone(ZoneOffset.UTC);
    /** Purpose of shared report book PDFs (V73). */
    public static final String REPORT_BOOK = "REPORT_BOOK";

    private final JdbcClient jdbc;
    private final FileStore store;
    private final FileLinks links;
    private final FileProperties properties;
    private final Clock clock;
    private final VirusScanner scanner;
    private final TransactionTemplate tx;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc       JDBC client
     * @param store      content store
     * @param links      link signer
     * @param properties settings
     * @param clock      clock
     * @param scanner    virus scanner for uploads (RISK-022)
     * @param tx         transaction for storing an upload (the scan runs before it, outside)
     */
    public FileService(JdbcClient jdbc, FileStore store, FileLinks links, FileProperties properties, Clock clock,
            VirusScanner scanner, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.store = store;
        this.links = links;
        this.properties = properties;
        this.clock = clock;
        this.scanner = scanner;
        this.tx = tx;
    }

    /**
     * 가져오기용 엑셀 업로드 (로그인 사용자).
     * Stores an Excel file uploaded for an import, owned by the current user. Whether the user may import
     * into a school is checked when the import job is requested.
     *
     * <p>The file is virus-scanned before anything is stored, outside the transaction, so a slow scanner never
     * holds a database connection. Infected: {@code FILE_REJECTED}; scanner not answering:
     * {@code SERVICE_UNAVAILABLE} (never stored unscanned).
     *
     * @param fileName original name
     * @param content  bytes
     * @param schoolId school the upload is for, or {@code null}
     * @return the stored file
     */
    // req: API-JOB-03, RISK-022
    public StoredFile upload(String fileName, byte[] content, Long schoolId) {
        CurrentUser user = CurrentUsers.require();
        if (content.length > properties.uploadMaxBytes()) {
            throw new ApiException(ErrorCode.FILE_TOO_LARGE, Map.of("maxMb", properties.uploadMaxBytes() / (1024 * 1024)));
        }
        XlsxUploadCheck.check(fileName, content);
        VirusScanner.Verdict verdict;
        try {
            verdict = scanner.scan(content);
        } catch (VirusScanner.ScannerUnavailableException e) {
            LOG.error("Virus scanner unavailable, upload refused: {}", e.getMessage());
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        if (!verdict.clean()) {
            LOG.warn("Upload refused, virus found: {} (user {}, {} bytes)", verdict.signature(), user.userId(),
                    content.length);
            throw new ApiException(ErrorCode.FILE_REJECTED);
        }
        // The content goes to storage before the short transaction that records it (no connection held during
        // the upload to S3); if recording fails, the stored object is removed again.
        Instant now = clock.instant();
        String key = newKey(now);
        store.put(key, content, XlsxUploadCheck.XLSX);
        try {
            return tx.execute(status -> insertRow(key, now, content, safeName(fileName), XlsxUploadCheck.XLSX,
                    "IMPORT_UPLOAD", schoolId, user.userId(), properties.uploadRetention()));
        } catch (RuntimeException e) {
            try {
                store.delete(key);
            } catch (RuntimeException cleanup) {
                LOG.warn("Could not remove stored upload {} after a failed insert", key, cleanup);
            }
            throw e;
        }
    }

    /**
     * 생성된 파일 저장 (작업·보고서).
     * Stores a generated file (error report, export) for its owner; used by jobs under system scope.
     *
     * @param content     bytes
     * @param fileName    download name
     * @param contentType media type
     * @param purpose     IMPORT_REPORT / EXPORT / TEMPLATE
     * @param schoolId    school or {@code null}
     * @param ownerUserId owner
     * @return the stored file
     */
    // req: FR-OPS-002, FR-STU-003 (error report)
    public StoredFile saveGenerated(byte[] content, String fileName, String contentType, String purpose, Long schoolId,
            Long ownerUserId) {
        return save(content, safeName(fileName), contentType, purpose, schoolId, ownerUserId,
                properties.resultRetention());
    }

    /**
     * 성적표 PDF 저장 (공유, 재공개 시까지 보관).
     * Stores a student's report book PDF. It is shared (staff of the school and the family download it, see
     * {@link #linkChecked}) and kept until the result is calculated again (S5-T04 expires it then).
     *
     * @param content     PDF bytes
     * @param fileName    download name
     * @param schoolId    school
     * @param ownerUserId who asked for it
     * @return the stored file
     */
    // req: FR-RES-004, ADR-009 #6, S5-T06
    public StoredFile saveReportBook(byte[] content, String fileName, long schoolId, long ownerUserId) {
        return save(content, safeName(fileName), "application/pdf", REPORT_BOOK, schoolId, ownerUserId, null);
    }

    /**
     * 공유 성적표 파일 링크 (호출자가 접근 확인 완료).
     * A short-lived link to a shared report book file for the caller. The caller has already checked that the
     * user may see the report book; the link is signed for this user only.
     *
     * @param fileId report book file
     * @return the link
     */
    // req: FR-RES-004, ADR-004 #8, S5-T06
    @Transactional(readOnly = true)
    public DownloadLink linkChecked(long fileId) {
        CurrentUser user = CurrentUsers.require();
        Row row = visibleRow(fileId, user.userId());
        Instant expires = links.expiryFromNow();
        String url = "/api/v1/files/" + fileId + "/content?expires=" + expires.getEpochSecond()
                + "&signature=" + links.sign(fileId, user.userId(), expires);
        return new DownloadLink(row.view(), url, expires);
    }

    /**
     * Content to storage first, then a short transaction records it (RA-3-02: no connection held while writing to
     * S3); if recording fails the stored object is removed again. Call it outside a transaction: inside one, the
     * insert joins it and the write happens while that transaction is open (S5-T13 review).
     */
    private StoredFile save(byte[] content, String fileName, String contentType, String purpose, Long schoolId,
            Long ownerUserId, Duration retention) {
        Instant now = clock.instant();
        String key = newKey(now);
        store.put(key, content, contentType);
        try {
            return tx.execute(status -> insertRow(key, now, content, fileName, contentType, purpose, schoolId,
                    ownerUserId, retention));
        } catch (RuntimeException e) {
            try {
                store.delete(key);
            } catch (RuntimeException cleanup) {
                LOG.warn("Could not remove stored file {} after a failed insert", key, cleanup);
            }
            throw e;
        }
    }

    private static String newKey(Instant now) {
        return DAY.format(now) + "/" + UUID.randomUUID();
    }

    private StoredFile insertRow(String key, Instant now, byte[] content, String fileName, String contentType,
            String purpose, Long schoolId, Long ownerUserId, Duration retention) {
        Instant expires = retention == null ? null : now.plus(retention);
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                insert into files (storage_key, file_name, content_type, size_bytes, sha256, purpose, owner_user_id,
                                   school_id, created_at, expires_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(key, fileName, contentType, content.length, sha256(content), purpose, ownerUserId, schoolId,
                        Timestamp.from(now), expires == null ? null : Timestamp.from(expires))
                .update(keys, "id");
        return new StoredFile(String.valueOf(keys.getKeyAs(Long.class)), fileName, contentType, content.length,
                purpose, now, expires);
    }

    /**
     * 다운로드 링크 (소유자만).
     * A short-lived download link for one of the caller's files.
     *
     * @param fileId file ID
     * @return the link
     */
    // req: API-JOB-02
    @Transactional(readOnly = true)
    public DownloadLink link(long fileId) {
        CurrentUser user = CurrentUsers.require();
        Row row = ownRow(fileId, user.userId());
        Instant expires = links.expiryFromNow();
        String url = "/api/v1/files/" + fileId + "/content?expires=" + expires.getEpochSecond()
                + "&signature=" + links.sign(fileId, user.userId(), expires);
        return new DownloadLink(row.view(), url, expires);
    }

    /**
     * 서명된 링크로 내용을 연다.
     * Opens a file through a signed link; the link must be valid, unexpired and for the caller.
     *
     * @param fileId    file ID
     * @param expires   expiry (epoch seconds) from the link
     * @param signature signature from the link
     * @return the content
     */
    // req: API-JOB-02, A.12 FILE_LINK_EXPIRED
    @Transactional(readOnly = true)
    public Download content(long fileId, long expires, String signature) {
        CurrentUser user = CurrentUsers.require();
        Instant until = Instant.ofEpochSecond(expires);
        if (!links.valid(fileId, user.userId(), until, signature)) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        if (links.expired(until)) {
            throw new ApiException(ErrorCode.FILE_LINK_EXPIRED);
        }
        Row row = visibleRow(fileId, user.userId());
        return new Download(row.view(), store.open(row.storageKey()));
    }

    /**
     * 작업이 파일 내용을 읽는다 (시스템 범위).
     * Reads a file's bytes for a job (runs under system scope; the job checks it belongs to its requester).
     *
     * @param fileId      file ID
     * @param ownerUserId expected owner
     * @return the bytes
     */
    // req: FR-STU-003 (import reads the upload)
    @Transactional(readOnly = true)
    public byte[] readForJob(long fileId, long ownerUserId) {
        Row row = ownRow(fileId, ownerUserId);
        try (InputStream in = store.open(row.storageKey())) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record Row(long id, String storageKey, String fileName, String contentType, long size, String purpose,
            Long owner, Instant createdAt, Instant expiresAt) {
        StoredFile view() {
            return new StoredFile(String.valueOf(id), fileName, contentType, size, purpose, createdAt, expiresAt);
        }
    }

    private Row ownRow(long fileId, long userId) {
        return row(fileId, userId, false);
    }

    /**
     * The caller's own file, or a shared report book: its link was issued only after the report book access check
     * (and on PostgreSQL the files rule lets only those who see the report_book_files row read it, V74).
     */
    private Row visibleRow(long fileId, long userId) {
        return row(fileId, userId, true);
    }

    private Row row(long fileId, long userId, boolean sharedReportBook) {
        Row row = jdbc.sql("""
                select id, storage_key, file_name, content_type, size_bytes, purpose, owner_user_id, created_at,
                       expires_at
                from files where id = ?""").param(fileId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getString(6), (Long) rs.getObject(7, Long.class),
                        rs.getTimestamp(8).toInstant(),
                        rs.getTimestamp(9) == null ? null : rs.getTimestamp(9).toInstant()))
                .optional()
                .filter(r -> r.owner() != null && r.owner() == userId
                        || sharedReportBook && REPORT_BOOK.equals(r.purpose()))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (row.expiresAt() != null && !clock.instant().isBefore(row.expiresAt())) {
            throw new ApiException(ErrorCode.FILE_LINK_EXPIRED);
        }
        return row;
    }

    /** Keeps letters (any script), digits, space, dot, dash, underscore and brackets; max 200 characters. */
    static String safeName(String name) {
        String base = name == null ? "file" : name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        String cleaned = base.replaceAll("[^\\p{L}\\p{M}\\p{N} ._()\\-]", "_").strip();
        if (cleaned.isEmpty() || cleaned.startsWith(".")) {
            cleaned = "file" + cleaned;
        }
        return cleaned.length() > 200 ? cleaned.substring(cleaned.length() - 200) : cleaned;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
