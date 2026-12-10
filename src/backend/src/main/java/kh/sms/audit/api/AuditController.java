package kh.sms.audit.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import kh.sms.audit.application.AuditViewService;
import kh.sms.audit.application.AuditViewService.AuditLogView;
import kh.sms.shared.web.PageResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 감사 로그 조회 API.
 * Audit log views (API §9.20): one record's history, or what one user changed (at most 31 days).
 */
// req: API-AUD-01, API-AUD-02, FR-OPS-001, S7-T09
@Tag(name = "25 Audit", description = "Who changed what: one record's history, one user's changes (API-AUD)")
@RestController
@RequestMapping("/api/v1")
public class AuditController {

    private final AuditViewService audit;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param audit audit views
     */
    public AuditController(AuditViewService audit) {
        this.audit = audit;
    }

    /**
     * 감사 로그 검색.
     * Searches the audit log, newest first: {@code tableName} and {@code recordId}, or {@code userId}, {@code from}
     * and {@code to} (Cambodian dates, at most 31 days).
     *
     * @param tableName table
     * @param recordId  row
     * @param userId    user
     * @param from      first day
     * @param to        last day
     * @param cursor    next page
     * @param limit     records per page
     * @return one page of records, personal data masked
     */
    // req: API-AUD-01, API-AUD-02
    @GetMapping("/audit-logs")
    public ResponseEntity<PageResponse<AuditLogView>> search(@RequestParam(required = false) String tableName,
            @RequestParam(required = false) Long recordId, @RequestParam(required = false) Long userId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(audit.search(tableName, recordId, userId, from, to, cursor, limit));
    }
}
