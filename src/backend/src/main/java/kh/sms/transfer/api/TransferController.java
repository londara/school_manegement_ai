package kh.sms.transfer.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import kh.sms.shared.web.PageResponse;
import kh.sms.transfer.application.TransferService;
import kh.sms.transfer.application.TransferService.Acceptance;
import kh.sms.transfer.application.TransferService.NewTransfer;
import kh.sms.transfer.application.TransferService.SchoolOption;
import kh.sms.transfer.application.TransferService.TransferDetail;
import kh.sms.transfer.application.TransferService.TransferRow;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 전학 API.
 * Transfers between schools (API §9.15).
 */
// req: FR-TRF-001..004, API-TRF-01..04, S7-T04
@Tag(name = "21 Transfers", description = "Transfers between schools: request, incoming / outgoing, accept, reject, "
        + "cancel (API-TRF)")
@RestController
@RequestMapping("/api/v1")
public class TransferController {

    /**
     * 전학 요청.
     * Transfer request.
     *
     * @param studentId        student
     * @param toSchoolId       receiving school (empty for TO_OUTSIDE)
     * @param transferType     LEVEL_CHANGE, MID_YEAR, BETWEEN_YEARS or TO_OUTSIDE
     * @param reason           reason
     * @param transferLetterNo official letter number
     * @param leftOn           last day at this school
     */
    public record TransferRequest(@NotNull Long studentId, Long toSchoolId, @NotBlank String transferType,
            @NotBlank @Size(max = 300) String reason, @Size(max = 50) String transferLetterNo, LocalDate leftOn) {
    }

    /**
     * 수락 요청.
     * Accept request.
     *
     * @param version    version the client saw
     * @param classId    class of the receiving school
     * @param enrolledOn first day
     * @param repeater   repeating the grade
     */
    public record AcceptRequest(@NotNull Integer version, @NotNull Long classId, LocalDate enrolledOn,
            Boolean repeater) {
    }

    /**
     * 거절 요청.
     * Reject request.
     *
     * @param version version the client saw
     * @param reason  why
     */
    public record RejectRequest(@NotNull Integer version, @NotBlank @Size(max = 300) String reason) {
    }

    /**
     * 취소 요청.
     * Cancel request.
     *
     * @param version version the client saw
     */
    public record CancelRequest(@NotNull Integer version) {
    }

    private final TransferService transfers;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param transfers transfer service
     */
    public TransferController(TransferService transfers) {
        this.transfers = transfers;
    }

    /**
     * 전학 요청 (보내는 학교).
     * Requests a transfer (the sending school).
     *
     * @param body request
     * @return 201 with the transfer
     */
    // req: API-TRF-01
    @PostMapping("/transfers")
    public ResponseEntity<TransferRow> request(@Valid @RequestBody TransferRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(transfers.request(new NewTransfer(body.studentId(),
                body.toSchoolId(), body.transferType(), body.reason(), body.transferLetterNo(), body.leftOn())));
    }

    /**
     * 학교의 전학 목록.
     * A school's incoming or outgoing transfers, newest first.
     *
     * @param schoolId    school
     * @param direction   incoming or outgoing
     * @param status      optional status
     * @param studentCode optional exact student code (find the student)
     * @param cursor      cursor
     * @param limit       page size
     * @return the page
     */
    // req: API-TRF-02
    @GetMapping("/schools/{schoolId}/transfers")
    public ResponseEntity<PageResponse<TransferRow>> list(@PathVariable long schoolId,
            @RequestParam(defaultValue = "incoming") String direction, @RequestParam(required = false) String status,
            @RequestParam(required = false) String studentCode, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(transfers.list(schoolId, direction, status, studentCode, cursor, limit));
    }

    /**
     * 전학 상세 (학생 요약 + 연도별 이력).
     * One transfer with the student's yearly history summary.
     *
     * @param id transfer
     * @return the detail
     */
    // req: API-TRF-02
    @GetMapping("/transfers/{id}")
    public ResponseEntity<TransferDetail> get(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transfers.get(id));
    }

    /**
     * 받는 학교 찾기.
     * Finds receiving schools by name or EMIS code.
     *
     * @param q search text (at least 2 characters)
     * @return at most 20 schools
     */
    // req: API-TRF-01
    @GetMapping("/transfers/schools")
    public List<SchoolOption> schools(@RequestParam(required = false) String q) {
        return transfers.schools(q);
    }

    /**
     * 수락 (받는 학교).
     * Accepts into a class of the receiving school.
     *
     * @param id   transfer
     * @param body class and version
     * @return the transfer
     */
    // req: API-TRF-03
    @PostMapping("/transfers/{id}/accept")
    public TransferRow accept(@PathVariable long id, @Valid @RequestBody AcceptRequest body) {
        return transfers.accept(id, body.version(), new Acceptance(body.classId(), body.enrolledOn(), body.repeater()));
    }

    /**
     * 거절 (받는 학교).
     * Rejects with a reason (the receiving school).
     *
     * @param id   transfer
     * @param body reason and version
     * @return the transfer
     */
    // req: API-TRF-04
    @PostMapping("/transfers/{id}/reject")
    public TransferRow reject(@PathVariable long id, @Valid @RequestBody RejectRequest body) {
        return transfers.reject(id, body.version(), body.reason());
    }

    /**
     * 취소 (보내는 학교).
     * Cancels a waiting transfer (the sending school).
     *
     * @param id   transfer
     * @param body version
     * @return the transfer
     */
    // req: API-TRF-04
    @PostMapping("/transfers/{id}/cancel")
    public TransferRow cancel(@PathVariable long id, @Valid @RequestBody CancelRequest body) {
        return transfers.cancel(id, body.version());
    }
}
