package kh.sms.org.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Set;
import kh.sms.org.application.SchoolService;
import kh.sms.org.application.SchoolService.SchoolDetail;
import kh.sms.org.application.SchoolService.SchoolRow;
import kh.sms.org.application.SchoolService.SchoolValues;
import kh.sms.shared.web.PageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 학교 API.
 * School endpoints (API §9.4).
 */
// req: FR-ADM-001, API-SCH-01..05
@Tag(name = "05 Schools", description = "Schools in scope (API-SCH)")
@RestController
@RequestMapping("/api/v1/schools")
public class SchoolController {

    /**
     * 학교 생성 요청.
     * School creation request.
     *
     * @param emisCode   EMIS code (optional)
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param districtId district
     * @param communeId  commune
     * @param village    village
     * @param phone      phone
     * @param email      email
     * @param levelIds   levels taught (1 primary, 2 lower secondary, 3 upper secondary)
     */
    public record CreateSchoolRequest(
            @Size(max = 20) String emisCode,
            @NotBlank @Size(max = 200) String nameKh,
            @Size(max = 200) String nameEn,
            @NotNull Long districtId,
            Long communeId,
            @Size(max = 100) String village,
            @Pattern(regexp = "^[+0-9 ]{6,20}$") String phone,
            @Email @Size(max = 150) String email,
            @NotEmpty Set<Integer> levelIds) {
    }

    /**
     * 학교 수정 요청 (버전 필수, 보낸 값만 변경).
     * School update request; {@code version} required, only fields sent change.
     *
     * @param version    version the client saw
     * @param emisCode   EMIS code
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param districtId district
     * @param communeId  commune
     * @param village    village
     * @param phone      phone
     * @param email      email
     * @param isActive   active flag
     */
    public record UpdateSchoolRequest(
            @NotNull Integer version,
            @Size(max = 20) String emisCode,
            @Size(min = 1, max = 200) String nameKh,
            @Size(max = 200) String nameEn,
            Long districtId,
            Long communeId,
            @Size(max = 100) String village,
            @Pattern(regexp = "^[+0-9 ]{6,20}$") String phone,
            @Email @Size(max = 150) String email,
            Boolean isActive) {
    }

    /**
     * 단계 교체 요청.
     * Level replacement request.
     *
     * @param levelIds levels taught
     */
    public record LevelsRequest(@NotEmpty Set<Integer> levelIds) {
    }

    private final SchoolService schools;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param schools school service
     */
    public SchoolController(SchoolService schools) {
        this.schools = schools;
    }

    /**
     * 범위 안 학교 목록.
     * Schools in scope.
     *
     * @param provinceId province filter
     * @param districtId district filter
     * @param levelId    level filter
     * @param q          search text
     * @param isActive   active filter
     * @param cursor     cursor
     * @param limit      page size
     * @return the page
     */
    // req: API-SCH-01
    @GetMapping
    public PageResponse<SchoolRow> list(@RequestParam(required = false) Long provinceId,
            @RequestParam(required = false) Long districtId, @RequestParam(required = false) Long levelId,
            @RequestParam(required = false) String q, @RequestParam(required = false) Boolean isActive,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
        return schools.list(new SchoolService.Filter(provinceId, districtId, levelId, q, isActive), cursor, limit);
    }

    /**
     * 학교 상세.
     * School details.
     *
     * @param schoolId school ID
     * @return details
     */
    // req: API-SCH-02
    @GetMapping("/{schoolId}")
    public SchoolDetail get(@PathVariable long schoolId) {
        return schools.get(schoolId);
    }

    /**
     * 학교 생성.
     * Creates a school.
     *
     * @param body request
     * @return 201 with the school
     */
    // req: API-SCH-03
    @PostMapping
    public ResponseEntity<SchoolDetail> create(@Valid @RequestBody CreateSchoolRequest body) {
        SchoolDetail created = schools.create(new SchoolValues(body.emisCode(), body.nameKh(), body.nameEn(),
                body.districtId(), body.communeId(), body.village(), body.phone(), body.email(), true,
                body.levelIds()));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * 학교 수정.
     * Updates a school.
     *
     * @param schoolId school ID
     * @param body     request
     * @return the school
     */
    // req: API-SCH-04
    @PatchMapping("/{schoolId}")
    public SchoolDetail update(@PathVariable long schoolId, @Valid @RequestBody UpdateSchoolRequest body) {
        return schools.update(schoolId, body.version(), new SchoolValues(body.emisCode(), body.nameKh(),
                body.nameEn(), body.districtId(), body.communeId(), body.village(), body.phone(), body.email(),
                body.isActive(), null));
    }

    /**
     * 가르치는 단계 교체.
     * Replaces the levels taught.
     *
     * @param schoolId school ID
     * @param body     levels
     * @return the school
     */
    // req: API-SCH-05
    @PutMapping("/{schoolId}/levels")
    public SchoolDetail levels(@PathVariable long schoolId, @Valid @RequestBody LevelsRequest body) {
        return schools.replaceLevels(schoolId, body.levelIds());
    }
}
