package kh.sms.people.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import kh.sms.jobs.XlsxUploadCheck;
import kh.sms.people.application.StaffImportService;
import kh.sms.people.application.StudentImportService;
import kh.sms.people.application.StudentImportService.Queued;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 엑셀 가져오기 API: 양식 다운로드, 가져오기 작업 시작 (202, 진행은 /jobs/{id}).
 * Excel import endpoints: download a template, start an import job (202; progress at {@code /jobs/{id}}).
 * Flow: upload with {@code POST /files/uploads} → start the import with the file ID → poll the job → on
 * {@code IMPORT_ROW_ERRORS} download the report from the job's {@code resultFileId}.
 */
// req: FR-STU-003, API-STU-12, API-STU-13, API-STF-07
@Tag(name = "10 Excel import", description = "Templates and import jobs for students and staff (API-STU-12/13, API-STF-07)")
@RestController
@RequestMapping("/api/v1")
public class ImportController {

    /**
     * 학생 가져오기 요청.
     * Student import request.
     *
     * @param fileId            uploaded file
     * @param confirmDuplicates import rows that look like existing students too
     */
    public record StudentImportRequest(@NotNull Long fileId, Boolean confirmDuplicates) {
    }

    /**
     * 교직원 가져오기 요청.
     * Staff import request.
     *
     * @param fileId uploaded file
     */
    public record StaffImportRequest(@NotNull Long fileId) {
    }

    private final StudentImportService students;
    private final StaffImportService staff;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param students student import
     * @param staff    staff import
     */
    public ImportController(StudentImportService students, StaffImportService staff) {
        this.students = students;
        this.staff = staff;
    }

    /**
     * 학생 양식.
     * Student template.
     *
     * @return the xlsx file
     */
    // req: API-STU-13
    @GetMapping("/students/import-template")
    public ResponseEntity<byte[]> studentTemplate() {
        return xlsx(students.template(), "student-import-template.xlsx");
    }

    /**
     * 학생 가져오기 시작.
     * Starts a student import.
     *
     * @param schoolId school
     * @param body     request
     * @return 202 with the job ID
     */
    // req: API-STU-12
    @PostMapping("/schools/{schoolId}/students/import")
    public ResponseEntity<Queued> importStudents(@PathVariable long schoolId,
            @Valid @RequestBody StudentImportRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(students.start(schoolId, body.fileId(), Boolean.TRUE.equals(body.confirmDuplicates())));
    }

    /**
     * 교직원 양식.
     * Staff template.
     *
     * @return the xlsx file
     */
    // req: API-STF-07
    @GetMapping("/staff/import-template")
    public ResponseEntity<byte[]> staffTemplate() {
        return xlsx(staff.template(), "staff-import-template.xlsx");
    }

    /**
     * 교직원 가져오기 시작.
     * Starts a staff import.
     *
     * @param schoolId school
     * @param body     request
     * @return 202 with the job ID
     */
    // req: API-STF-07
    @PostMapping("/schools/{schoolId}/staff/import")
    public ResponseEntity<Queued> importStaff(@PathVariable long schoolId, @Valid @RequestBody StaffImportRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(staff.start(schoolId, body.fileId()));
    }

    private static ResponseEntity<byte[]> xlsx(byte[] content, String name) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XlsxUploadCheck.XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build()
                        .toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(content);
    }
}
