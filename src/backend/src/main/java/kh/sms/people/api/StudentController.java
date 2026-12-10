package kh.sms.people.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import kh.sms.people.application.FamilyAccountService;
import kh.sms.people.application.FamilyAccountService.NewLogin;
import kh.sms.people.application.GuardianService;
import kh.sms.people.application.GuardianService.GuardianValues;
import kh.sms.people.application.GuardianService.LinkedGuardian;
import kh.sms.people.application.StudentService;
import kh.sms.people.application.StudentService.Filter;
import kh.sms.people.application.StudentService.Sensitive;
import kh.sms.people.application.StudentService.StudentDetail;
import kh.sms.people.application.StudentService.StudentRow;
import kh.sms.people.application.StudentService.StudentValues;
import kh.sms.shared.web.PageResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 학생·보호자 API.
 * Student and guardian endpoints (API §9.7).
 */
// req: FR-STU-001/002/004/005/008, API-STU-01, API-STU-03..09
@Tag(name = "09 Students and guardians", description = "Students, sensitive fields, guardians (API-STU)")
@RestController
@RequestMapping("/api/v1")
public class StudentController {

    private static final String PHONE = "^[+0-9 ]{6,20}$";
    /** On edit an empty phone clears it. */
    private static final String PHONE_OR_EMPTY = "^$|^[+0-9 ]{6,20}$";
    private static final String GENDER = "^[MF]$";

    /**
     * 민감 정보 입력.
     * Class S fields.
     *
     * @param ethnicity      ethnic group
     * @param hasDisability  has a disability
     * @param disabilityNote note
     * @param isIdPoor       ID Poor household
     * @param idPoorLevel    1 or 2
     * @param idPoorNumber   card number
     */
    public record SensitiveRequest(@Size(max = 50) String ethnicity, Boolean hasDisability,
            @Size(max = 300) String disabilityNote, Boolean isIdPoor, @Min(1) @Max(2) Integer idPoorLevel,
            @Size(max = 30) String idPoorNumber) {

        Sensitive toSensitive() {
            return new Sensitive(ethnicity, hasDisability, disabilityNote, isIdPoor, idPoorLevel, idPoorNumber);
        }
    }

    /**
     * 학생 생성 요청.
     * New student.
     *
     * @param schoolId         school
     * @param studentCode      official code (empty = temporary code)
     * @param nameKh           Khmer name
     * @param nameLatin        Latin name
     * @param gender           M / F
     * @param dateOfBirth      date of birth
     * @param placeOfBirth     place of birth
     * @param communeId        commune
     * @param village          village
     * @param addressDetail    house / street
     * @param sensitive        class S fields (needs STUDENT_SENSITIVE_VIEW)
     * @param confirmDuplicate create even when a possible duplicate exists
     */
    public record CreateStudentRequest(@NotNull Long schoolId, @Size(max = 30) String studentCode,
            @NotBlank @Size(max = 200) String nameKh, @Size(max = 200) String nameLatin,
            @NotBlank @Pattern(regexp = GENDER) String gender, @NotNull @Past LocalDate dateOfBirth,
            @Size(max = 200) String placeOfBirth, Long communeId, @Size(max = 100) String village,
            @Size(max = 300) String addressDetail, @Valid SensitiveRequest sensitive, Boolean confirmDuplicate) {
    }

    /**
     * 학생 수정 요청 (버전 필수).
     * Student update; {@code version} required, only fields sent change.
     *
     * @param version       version the client saw
     * @param studentCode   new official code
     * @param nameKh        Khmer name
     * @param nameLatin     Latin name
     * @param gender        M / F
     * @param dateOfBirth   date of birth
     * @param placeOfBirth  place of birth
     * @param communeId     commune
     * @param village       village
     * @param addressDetail house / street
     * @param sensitive     class S fields (replaces all; needs STUDENT_SENSITIVE_VIEW)
     */
    public record UpdateStudentRequest(@NotNull Integer version, @Size(max = 30) String studentCode,
            @Size(min = 1, max = 200) String nameKh, @Size(max = 200) String nameLatin,
            @Pattern(regexp = GENDER) String gender, @Past LocalDate dateOfBirth,
            @Size(max = 200) String placeOfBirth, Long communeId, @Size(max = 100) String village,
            @Size(max = 300) String addressDetail, @Valid SensitiveRequest sensitive) {
    }

    /**
     * 보호자 연결 요청 (guardianId 또는 새 보호자).
     * Guardian link: an existing {@code guardianId} or a new guardian.
     *
     * @param guardianId   existing guardian
     * @param nameKh       new guardian's Khmer name
     * @param nameLatin    Latin name
     * @param gender       M / F
     * @param phone        phone
     * @param occupation   occupation
     * @param relationship relationship
     * @param isPrimary    main contact
     */
    public record LinkGuardianRequest(Long guardianId, @Size(max = 200) String nameKh,
            @Size(max = 200) String nameLatin, @Pattern(regexp = GENDER) String gender,
            @Pattern(regexp = PHONE) String phone, @Size(max = 100) String occupation,
            @NotBlank String relationship, Boolean isPrimary) {
    }

    /**
     * 보호자 수정 요청.
     * Guardian update.
     *
     * @param version    version the client saw
     * @param nameKh     Khmer name
     * @param nameLatin  Latin name
     * @param gender     M / F
     * @param phone      phone
     * @param occupation occupation
     */
    public record UpdateGuardianRequest(@NotNull Integer version, @Size(min = 1, max = 200) String nameKh,
            @Size(max = 200) String nameLatin, @Pattern(regexp = GENDER) String gender,
            @Pattern(regexp = PHONE_OR_EMPTY) String phone, @Size(max = 100) String occupation) {
    }

    /**
     * 로그인 만들기 요청.
     * A family login; without a username one is made (guardian {@code p<id>}, student: the student code).
     *
     * @param username username or {@code null}
     */
    public record AccountRequest(@Size(min = 3, max = 100) @Pattern(regexp = "^[A-Za-z0-9._-]+$") String username) {
    }

    private final StudentService students;
    private final GuardianService guardians;
    private final FamilyAccountService accounts;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param students  student service
     * @param guardians guardian service
     * @param accounts  parent and student logins
     */
    public StudentController(StudentService students, GuardianService guardians, FamilyAccountService accounts) {
        this.students = students;
        this.guardians = guardians;
        this.accounts = accounts;
    }

    /**
     * 보호자 로그인 만들기.
     * Creates a parent login for the guardian; the temporary password is shown once (never cached).
     *
     * @param guardianId guardian
     * @param body       optional username
     * @return 201 with the login
     */
    // req: API-STU-10
    @PostMapping("/guardians/{guardianId}/account")
    public ResponseEntity<NewLogin> guardianAccount(@PathVariable long guardianId,
            @Valid @RequestBody(required = false) AccountRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(accounts.guardianLogin(guardianId, body == null ? null : body.username()));
    }

    /**
     * 보호자 로그인의 텔레그램 연결 코드.
     * A Telegram link code for the guardian's login, shown or printed by the school (10 minutes, single use).
     *
     * @param guardianId guardian (must already have a login)
     * @param replace    {@code true} to make a code for a login that is already linked (else 409)
     * @return 201 with the code (never cached)
     */
    // req: FR-PAR-001, UC-006 step 1, S6-T04
    @PostMapping("/guardians/{guardianId}/telegram-link-code")
    public ResponseEntity<kh.sms.communication.application.TelegramLinkService.LinkCode> guardianTelegramCode(
            @PathVariable long guardianId, @RequestParam(defaultValue = "false") boolean replace) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(accounts.guardianLinkCode(guardianId, replace));
    }

    /**
     * 학생 로그인 만들기 (10–12학년).
     * Creates a login for an upper-secondary student (grades 10–12, AMB-004).
     *
     * @param studentId student
     * @param body      optional username
     * @return 201 with the login
     */
    // req: FR-PAR-003, AMB-004
    @PostMapping("/students/{studentId}/account")
    public ResponseEntity<NewLogin> studentAccount(@PathVariable long studentId,
            @Valid @RequestBody(required = false) AccountRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(accounts.studentLogin(studentId, body == null ? null : body.username()));
    }

    /**
     * 보호자 로그인의 새 임시 비밀번호.
     * Issues a new temporary password for the guardian's login (it works 72 h); shown once, never cached.
     *
     * @param guardianId guardian (must already have a login)
     * @return 200 with the login and the new temporary password
     */
    // req: S7-T03 (RA-5-06), API-STU-10
    @PostMapping("/guardians/{guardianId}/account/password-reset")
    public ResponseEntity<NewLogin> guardianPasswordReset(@PathVariable long guardianId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(accounts.guardianPasswordReset(guardianId));
    }

    /**
     * 학생 로그인의 새 임시 비밀번호.
     * Issues a new temporary password for the student's login (it works 72 h); shown once, never cached.
     *
     * @param studentId student (must already have a login)
     * @return 200 with the login and the new temporary password
     */
    // req: S7-T03 (RA-5-06), FR-PAR-003
    @PostMapping("/students/{studentId}/account/password-reset")
    public ResponseEntity<NewLogin> studentPasswordReset(@PathVariable long studentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(accounts.studentPasswordReset(studentId));
    }

    /**
     * 학교 학생 목록.
     * Students of a school.
     *
     * @param schoolId      school
     * @param gradeId       grade
     * @param classId       class
     * @param gender        gender
     * @param q             search text
     * @param temporaryOnly only temporary codes
     * @param cursor        cursor
     * @param limit         page size
     * @return the page
     */
    // req: API-STU-01
    @GetMapping("/schools/{schoolId}/students")
    public PageResponse<StudentRow> list(@PathVariable long schoolId, @RequestParam(required = false) Integer gradeId,
            @RequestParam(required = false) Long classId, @RequestParam(required = false) String gender,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "false") boolean temporaryOnly,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
        return students.list(schoolId, new Filter(gradeId, classId, gender, q, temporaryOnly), cursor, limit);
    }

    /**
     * 학생 상세.
     * Student details.
     *
     * @param studentId student
     * @return details
     */
    // req: API-STU-03
    @GetMapping("/students/{studentId}")
    public StudentDetail get(@PathVariable long studentId) {
        return students.get(studentId);
    }

    /**
     * 학생 생성.
     * Creates a student.
     *
     * @param body request
     * @return 201 with the student
     */
    // req: API-STU-04
    @PostMapping("/students")
    public ResponseEntity<StudentDetail> create(@Valid @RequestBody CreateStudentRequest body) {
        StudentValues values = new StudentValues(body.studentCode(), body.nameKh(), body.nameLatin(), body.gender(),
                body.dateOfBirth(), body.placeOfBirth(), body.communeId(), body.village(), body.addressDetail(),
                body.sensitive() == null ? null : body.sensitive().toSensitive());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(students.create(body.schoolId(), values, Boolean.TRUE.equals(body.confirmDuplicate())));
    }

    /**
     * 학생 수정.
     * Updates a student.
     *
     * @param studentId student
     * @param body      request
     * @return the student
     */
    // req: API-STU-05
    @PatchMapping("/students/{studentId}")
    public StudentDetail update(@PathVariable long studentId, @Valid @RequestBody UpdateStudentRequest body) {
        return students.update(studentId, body.version(), new StudentValues(body.studentCode(), body.nameKh(),
                body.nameLatin(), body.gender(), body.dateOfBirth(), body.placeOfBirth(), body.communeId(),
                body.village(), body.addressDetail(),
                body.sensitive() == null ? null : body.sensitive().toSensitive()));
    }

    /**
     * 학생의 보호자.
     * Guardians of a student.
     *
     * @param studentId student
     * @return guardians
     */
    // req: API-STU-06
    @GetMapping("/students/{studentId}/guardians")
    public List<LinkedGuardian> guardians(@PathVariable long studentId) {
        return guardians.list(studentId);
    }

    /**
     * 보호자 연결.
     * Links a guardian.
     *
     * @param studentId student
     * @param body      request
     * @return 201 with the student's guardians
     */
    // req: API-STU-07
    @PostMapping("/students/{studentId}/guardians")
    public ResponseEntity<List<LinkedGuardian>> link(@PathVariable long studentId,
            @Valid @RequestBody LinkGuardianRequest body) {
        GuardianValues values = body.guardianId() != null ? null
                : new GuardianValues(body.nameKh(), body.nameLatin(), body.gender(), body.phone(), body.occupation());
        return ResponseEntity.status(HttpStatus.CREATED).body(guardians.link(studentId, body.guardianId(), values,
                body.relationship(), Boolean.TRUE.equals(body.isPrimary())));
    }

    /**
     * 보호자 연결 해제.
     * Unlinks a guardian.
     *
     * @param studentId  student
     * @param guardianId guardian
     * @return 204
     */
    // req: API-STU-08
    @DeleteMapping("/students/{studentId}/guardians/{guardianId}")
    public ResponseEntity<Void> unlink(@PathVariable long studentId, @PathVariable long guardianId) {
        guardians.unlink(studentId, guardianId);
        return ResponseEntity.noContent().build();
    }

    /**
     * 보호자 수정.
     * Updates a guardian.
     *
     * @param guardianId guardian
     * @param body       request
     * @return the guardian's values
     */
    // req: API-STU-09
    @PatchMapping("/guardians/{guardianId}")
    public GuardianValues updateGuardian(@PathVariable long guardianId, @Valid @RequestBody UpdateGuardianRequest body) {
        return guardians.update(guardianId, body.version(), new GuardianValues(body.nameKh(), body.nameLatin(),
                body.gender(), body.phone(), body.occupation()));
    }
}
