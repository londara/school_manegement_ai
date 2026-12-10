package kh.sms.history.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import kh.sms.history.application.HistoryService;
import kh.sms.history.application.HistoryService.Certificate;
import kh.sms.history.application.HistoryService.CertificateInput;
import kh.sms.history.application.HistoryService.PriorYear;
import kh.sms.history.application.HistoryService.PriorYearInput;
import kh.sms.history.application.HistoryService.Timeline;
import kh.sms.history.application.PriorEducationImportService;
import kh.sms.jobs.XlsxUploadCheck;
import kh.sms.people.application.StudentImportService.Queued;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 학생 이력 API: 연표, 이전 학년, 증명서, 이전 학년 가져오기.
 * Student history: the timeline from Grade 1, years before the system, certificates, and the prior-year import.
 */
// req: API-STU-11, API-TRF-05, API-TRF-07, API-TRF-08, FR-STU-006/007, FR-TRF-005, S7-T05
@Tag(name = "22 History", description = "Timeline from Grade 1, prior years, certificates (API-STU-11, API-TRF-05/07/08)")
@RestController
@RequestMapping("/api/v1")
public class HistoryController {

    /**
     * 가져오기 요청.
     * Import request.
     *
     * @param fileId uploaded file
     */
    public record ImportRequest(@NotNull Long fileId) {
    }

    private final HistoryService history;
    private final PriorEducationImportService imports;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param history history
     * @param imports prior-year import
     */
    public HistoryController(HistoryService history, PriorEducationImportService imports) {
        this.history = history;
        this.imports = imports;
    }

    /**
     * 연표.
     * The student's timeline.
     *
     * @param studentId student
     * @return the timeline
     */
    // req: API-STU-11
    @GetMapping("/students/{studentId}/history")
    public ResponseEntity<Timeline> timeline(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.timeline(studentId));
    }

    /**
     * 가족용 연표.
     * The child's timeline for the family (no transfers).
     *
     * @param studentId student
     * @return the timeline
     */
    // req: FR-PAR-002, FR-RES-006
    @GetMapping("/me/children/{studentId}/history")
    public ResponseEntity<Timeline> familyTimeline(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.familyTimeline(studentId));
    }

    /**
     * 이전 학년 목록.
     * Years before the system.
     *
     * @param studentId student
     * @return records
     */
    // req: API-TRF-07
    @GetMapping("/students/{studentId}/prior-education")
    public ResponseEntity<List<PriorYear>> priorYears(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.priorYears(studentId));
    }

    /**
     * 이전 학년 추가.
     * Adds a year before the system.
     *
     * @param studentId student
     * @param body      the year
     * @return 201 with the record
     */
    // req: API-TRF-07
    @PostMapping("/students/{studentId}/prior-education")
    public ResponseEntity<PriorYear> addPriorYear(@PathVariable long studentId, @RequestBody PriorYearInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(history.addPriorYear(studentId, body));
    }

    /**
     * 이전 학년 수정.
     * Edits a year before the system.
     *
     * @param studentId student
     * @param recordId  record
     * @param body      the year with its version
     * @return the record
     */
    // req: API-TRF-07
    @PutMapping("/students/{studentId}/prior-education/{recordId}")
    public PriorYear updatePriorYear(@PathVariable long studentId, @PathVariable long recordId,
            @RequestBody PriorYearInput body) {
        return history.updatePriorYear(studentId, recordId, body);
    }

    /**
     * 증명서 목록.
     * Certificates.
     *
     * @param studentId student
     * @return certificates
     */
    // req: API-TRF-05
    @GetMapping("/students/{studentId}/certificates")
    public ResponseEntity<List<Certificate>> certificates(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.certificateList(studentId));
    }

    /**
     * 증명서 추가.
     * Adds a certificate.
     *
     * @param studentId student
     * @param body      certificate
     * @return 201 with the certificate
     */
    // req: API-TRF-05
    @PostMapping("/students/{studentId}/certificates")
    public ResponseEntity<Certificate> addCertificate(@PathVariable long studentId,
            @RequestBody CertificateInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(history.addCertificate(studentId, body));
    }

    /**
     * 증명서 수정.
     * Edits a certificate.
     *
     * @param studentId     student
     * @param certificateId certificate
     * @param body          certificate with its version
     * @return the certificate
     */
    // req: API-TRF-05
    @PutMapping("/students/{studentId}/certificates/{certificateId}")
    public Certificate updateCertificate(@PathVariable long studentId, @PathVariable long certificateId,
            @RequestBody CertificateInput body) {
        return history.updateCertificate(studentId, certificateId, body);
    }

    /**
     * 이전 학년 양식.
     * The prior-year import template.
     *
     * @return the xlsx file
     */
    // req: API-TRF-08
    @GetMapping("/prior-education/import-template")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XlsxUploadCheck.XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("prior-years-import-template.xlsx").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(imports.template());
    }

    /**
     * 이전 학년 가져오기 시작.
     * Starts a prior-year import (202; progress at {@code /jobs/{id}}).
     *
     * @param schoolId school
     * @param body     request
     * @return 202 with the job ID
     */
    // req: API-TRF-08
    @PostMapping("/schools/{schoolId}/prior-education/import")
    public ResponseEntity<Queued> importPriorYears(@PathVariable long schoolId,
            @Valid @RequestBody ImportRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(imports.start(schoolId, body.fileId()));
    }
}
