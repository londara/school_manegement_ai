package kh.sms.people.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import kh.sms.people.application.StaffService;
import kh.sms.people.application.StaffService.Created;
import kh.sms.people.application.StaffService.LoginValues;
import kh.sms.people.application.StaffService.StaffDetail;
import kh.sms.people.application.StaffService.StaffRow;
import kh.sms.people.application.StaffService.StaffValues;
import kh.sms.shared.web.PageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 교직원 API.
 * Staff endpoints (API §9.6).
 */
// req: FR-ADM-004, API-STF-01..06
@Tag(name = "08 Staff", description = "Staff records and school assignments (API-STF)")
@RestController
@RequestMapping("/api/v1")
public class StaffController {

    private static final String PHONE = "^[+0-9 ]{6,20}$";
    /** On edit an empty phone clears it. */
    private static final String PHONE_OR_EMPTY = "^$|^[+0-9 ]{6,20}$";
    private static final String GENDER = "^[MF]$";
    private static final String USERNAME = "^[A-Za-z0-9._-]{3,100}$";

    /**
     * 로그인 생성 요청.
     * Login to create with the staff record.
     *
     * @param username username
     * @param roleCode school role (TEACHER, SCHOOL_ADMIN …)
     */
    public record LoginRequest(@NotBlank @Pattern(regexp = USERNAME) String username, @NotBlank String roleCode) {
    }

    /**
     * 교직원 생성 요청.
     * New staff member with the first assignment.
     *
     * @param schoolId      school
     * @param position      position
     * @param startDate     first day at the school
     * @param staffCode     civil-servant ID (optional)
     * @param nameKh        Khmer name
     * @param nameLatin     Latin name
     * @param gender        M / F
     * @param dateOfBirth   date of birth
     * @param phone         phone
     * @param qualification qualification
     * @param login         optional login
     */
    public record CreateStaffRequest(@NotNull Long schoolId, @NotBlank String position, @NotNull LocalDate startDate,
            @Size(max = 30) String staffCode, @NotBlank @Size(max = 200) String nameKh,
            @Size(max = 200) String nameLatin, @Pattern(regexp = GENDER) String gender, @Past LocalDate dateOfBirth,
            @Pattern(regexp = PHONE) String phone, @Size(max = 200) String qualification,
            @Valid LoginRequest login) {
    }

    /**
     * 교직원 수정 요청 (버전 필수, 보낸 값만 변경).
     * Staff update; {@code version} required, only fields sent change.
     *
     * @param version       version the client saw
     * @param staffCode     civil-servant ID
     * @param nameKh        Khmer name
     * @param nameLatin     Latin name
     * @param gender        M / F
     * @param dateOfBirth   date of birth
     * @param phone         phone
     * @param qualification qualification
     */
    public record UpdateStaffRequest(@NotNull Integer version, @Size(max = 30) String staffCode,
            @Size(min = 1, max = 200) String nameKh, @Size(max = 200) String nameLatin,
            @Pattern(regexp = GENDER) String gender, @Past LocalDate dateOfBirth,
            @Pattern(regexp = PHONE_OR_EMPTY) String phone, @Size(max = 200) String qualification) {
    }

    /**
     * 배치 요청 (staffId 또는 staffCode).
     * Assignment request: the person by {@code staffId} or {@code staffCode}.
     *
     * @param staffId   staff ID
     * @param staffCode staff code (transfer from another school)
     * @param position  position
     * @param startDate first day
     */
    public record AssignRequest(Long staffId, @Size(max = 30) String staffCode, @NotBlank String position,
            @NotNull LocalDate startDate) {
    }

    /**
     * 배치 종료 요청.
     * End of an assignment.
     *
     * @param endDate last day
     */
    public record EndRequest(@NotNull LocalDate endDate) {
    }

    private final StaffService staff;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param staff staff service
     */
    public StaffController(StaffService staff) {
        this.staff = staff;
    }

    /**
     * 학교 현재 교직원.
     * Current staff of a school.
     *
     * @param schoolId school
     * @param position position filter
     * @param q        search text
     * @param cursor   cursor
     * @param limit    page size
     * @return the page
     */
    // req: API-STF-01
    @GetMapping("/schools/{schoolId}/staff")
    public PageResponse<StaffRow> list(@PathVariable long schoolId, @RequestParam(required = false) String position,
            @RequestParam(required = false) String q, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit) {
        return staff.list(schoolId, position, q, cursor, limit);
    }

    /**
     * 교직원 상세와 이력.
     * Staff details and history.
     *
     * @param staffId staff
     * @return details
     */
    // req: API-STF-02
    @GetMapping("/staff/{staffId}")
    public StaffDetail get(@PathVariable long staffId) {
        return staff.get(staffId);
    }

    /**
     * 교직원 생성.
     * Creates a staff record.
     *
     * @param body request
     * @return 201 with the record (and a temporary password when a login was created)
     */
    // req: API-STF-03
    @PostMapping("/staff")
    public ResponseEntity<Created> create(@Valid @RequestBody CreateStaffRequest body) {
        LoginValues login = body.login() == null ? null
                : new LoginValues(body.login().username(), body.login().roleCode());
        return ResponseEntity.status(HttpStatus.CREATED).body(staff.create(body.schoolId(), body.position(),
                body.startDate(), new StaffValues(body.staffCode(), body.nameKh(), body.nameLatin(), body.gender(),
                        body.dateOfBirth(), body.phone(), body.qualification()), login));
    }

    /**
     * 교직원 수정.
     * Updates a staff record.
     *
     * @param staffId staff
     * @param body    request
     * @return details
     */
    // req: API-STF-04
    @PatchMapping("/staff/{staffId}")
    public StaffDetail update(@PathVariable long staffId, @Valid @RequestBody UpdateStaffRequest body) {
        return staff.update(staffId, body.version(), new StaffValues(body.staffCode(), body.nameKh(),
                body.nameLatin(), body.gender(), body.dateOfBirth(), body.phone(), body.qualification()));
    }

    /**
     * 학교에 배치.
     * Assigns a staff member to the school.
     *
     * @param schoolId school
     * @param body     request
     * @return 201 with the staff details
     */
    // req: API-STF-05
    @PostMapping("/schools/{schoolId}/staff-assignments")
    public ResponseEntity<StaffDetail> assign(@PathVariable long schoolId, @Valid @RequestBody AssignRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(staff.assign(schoolId, body.staffId(),
                body.staffCode(), body.position(), body.startDate()));
    }

    /**
     * 배치 종료.
     * Ends an assignment.
     *
     * @param assignmentId assignment
     * @param body         request
     * @return the staff details
     */
    // req: API-STF-06
    @PostMapping("/staff-assignments/{assignmentId}/end")
    public StaffDetail end(@PathVariable long assignmentId, @Valid @RequestBody EndRequest body) {
        return staff.endAssignment(assignmentId, body.endDate());
    }
}
