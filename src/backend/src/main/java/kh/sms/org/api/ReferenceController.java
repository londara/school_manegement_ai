package kh.sms.org.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.util.List;
import kh.sms.org.application.LocationImportService;
import kh.sms.org.application.ReferenceData;
import kh.sms.org.application.ReferenceService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 기준 데이터·지역 API (로그인 필요, 브라우저 캐시 1시간).
 * Reference data and locations (login required; browsers may cache them privately for 1 hour, API §6.4).
 */
// req: FR-ADM-008, API-LOC-01..04, API-REF-01..03
@Tag(name = "06 Reference data", description = "Levels, grades, tracks, provinces, districts, communes (API-LOC, API-REF)")
@RestController
@RequestMapping("/api/v1")
public class ReferenceController {

    private static final CacheControl PRIVATE_HOUR = CacheControl.maxAge(Duration.ofHours(1)).cachePrivate();

    private final ReferenceService reference;
    private final LocationImportService importer;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param reference reference data
     * @param importer  gazetteer import
     */
    public ReferenceController(ReferenceService reference, LocationImportService importer) {
        this.reference = reference;
        this.importer = importer;
    }

    /**
     * 교육 단계.
     * Education levels.
     *
     * @return levels
     */
    // req: API-REF-01
    @GetMapping("/education-levels")
    public ResponseEntity<List<ReferenceData.Level>> levels() {
        return ResponseEntity.ok().cacheControl(PRIVATE_HOUR).body(reference.reference().levels());
    }

    /**
     * 학년 1–12.
     * Grades 1–12.
     *
     * @return grades
     */
    // req: API-REF-02
    @GetMapping("/grades")
    public ResponseEntity<List<ReferenceData.Grade>> grades() {
        return ResponseEntity.ok().cacheControl(PRIVATE_HOUR).body(reference.reference().grades());
    }

    /**
     * 계열.
     * Tracks.
     *
     * @return tracks
     */
    // req: API-REF-03
    @GetMapping("/tracks")
    public ResponseEntity<List<ReferenceData.Track>> tracks() {
        return ResponseEntity.ok().cacheControl(PRIVATE_HOUR).body(reference.reference().tracks());
    }

    /**
     * 도 목록.
     * Provinces.
     *
     * @return provinces
     */
    // req: API-LOC-01
    @GetMapping("/provinces")
    public ResponseEntity<List<ReferenceData.Place>> provinces() {
        return ResponseEntity.ok().cacheControl(PRIVATE_HOUR).body(reference.provinces().items());
    }

    /**
     * 군 목록.
     * Districts of a province.
     *
     * @param provinceId province ID
     * @return districts
     */
    // req: API-LOC-02
    @GetMapping("/provinces/{provinceId}/districts")
    public ResponseEntity<List<ReferenceData.Place>> districts(@PathVariable long provinceId) {
        return ResponseEntity.ok().cacheControl(PRIVATE_HOUR).body(reference.districts(provinceId).items());
    }

    /**
     * 면 목록.
     * Communes of a district.
     *
     * @param districtId district ID
     * @return communes
     */
    // req: API-LOC-03
    @GetMapping("/districts/{districtId}/communes")
    public ResponseEntity<List<ReferenceData.Place>> communes(@PathVariable long districtId) {
        return ResponseEntity.ok().cacheControl(PRIVATE_HOUR).body(reference.communes(districtId).items());
    }

    /**
     * 국가 지명 CSV 가져오기 (SYSTEM_ADMIN).
     * Imports the national gazetteer CSV (SYSTEM_ADMIN).
     *
     * @param csv CSV text
     * @return counts
     */
    // req: API-LOC-04
    @PostMapping(path = "/locations/import", consumes = {"text/csv", MediaType.TEXT_PLAIN_VALUE})
    public LocationImportService.Result importLocations(@RequestBody String csv) {
        return importer.importCsv(csv);
    }
}
