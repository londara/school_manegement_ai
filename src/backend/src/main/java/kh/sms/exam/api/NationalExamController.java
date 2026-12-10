package kh.sms.exam.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import kh.sms.exam.application.NationalExamImportService;
import kh.sms.exam.application.NationalExamService;
import kh.sms.exam.application.NationalExamService.ExamInput;
import kh.sms.exam.application.NationalExamService.ExamResult;
import kh.sms.exam.application.NationalExamService.PassList;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 국가시험 결과 API.
 * Grade 9 / Grade 12 national exam results (API §9.14): entered or imported by the school (BR-041), the student's
 * results, the school's pass list.
 */
// req: API-NEX-01..03, FR-RES-006, BR-041, S7-T06
@Tag(name = "23 National exams", description = "Grade 9 / 12 results: entry, import, student results, pass list "
        + "(API-NEX)")
@RestController
@RequestMapping("/api/v1")
public class NationalExamController {

    /**
     * 가져오기 요청.
     * Import request.
     *
     * @param fileId         uploaded file
     * @param academicYearId year of the exam
     * @param examType       GRADE_9 or GRADE_12
     */
    public record ImportRequest(@NotNull Long fileId, @NotNull Long academicYearId, @NotBlank String examType) {
    }

    private final NationalExamService exams;
    private final NationalExamImportService imports;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param exams   results
     * @param imports import
     */
    public NationalExamController(NationalExamService exams, NationalExamImportService imports) {
        this.exams = exams;
        this.imports = imports;
    }

    /**
     * 결과 입력.
     * Enters one result for a student of the school.
     *
     * @param schoolId school the exam was sat from
     * @param body     result
     * @return 201 with the result
     */
    // req: API-NEX-01
    @PostMapping("/schools/{schoolId}/national-exams")
    public ResponseEntity<ExamResult> add(@PathVariable long schoolId, @RequestBody ExamInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(exams.add(schoolId, body));
    }

    /**
     * 결과 수정.
     * Edits a result.
     *
     * @param examResultId result
     * @param body         result with its version
     * @return the result
     */
    // req: API-NEX-01
    @PutMapping("/national-exams/{examResultId}")
    public ExamResult update(@PathVariable long examResultId, @RequestBody ExamInput body) {
        return exams.update(examResultId, body);
    }

    /**
     * 학생의 결과.
     * A student's results.
     *
     * @param studentId student
     * @return results
     */
    // req: API-NEX-02
    @GetMapping("/students/{studentId}/national-exams")
    public ResponseEntity<List<ExamResult>> forStudent(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(exams.forStudent(studentId));
    }

    /**
     * 학교 명단.
     * The school's list for one year and exam.
     *
     * @param schoolId       school
     * @param academicYearId year
     * @param examType       GRADE_9 or GRADE_12
     * @return the list
     */
    // req: API-NEX-03
    @GetMapping("/schools/{schoolId}/national-exams")
    public ResponseEntity<PassList> passList(@PathVariable long schoolId, @RequestParam long academicYearId,
            @RequestParam String examType) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(exams.passList(schoolId, academicYearId, examType));
    }

    /**
     * 가져오기 양식.
     * The import template.
     *
     * @return the xlsx file
     */
    // req: API-NEX-01
    @GetMapping("/national-exams/import-template")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XlsxUploadCheck.XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("national-exam-import-template.xlsx").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(imports.template());
    }

    /**
     * 가져오기 시작.
     * Starts an import (202; progress at {@code /jobs/{id}}).
     *
     * @param schoolId school
     * @param body     request
     * @return 202 with the job ID
     */
    // req: API-NEX-01
    @PostMapping("/schools/{schoolId}/national-exams/import")
    public ResponseEntity<Queued> importResults(@PathVariable long schoolId, @Valid @RequestBody ImportRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(imports.start(schoolId, body.fileId(), body.academicYearId(), body.examType()));
    }
}
