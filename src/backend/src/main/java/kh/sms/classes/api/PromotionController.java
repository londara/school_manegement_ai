package kh.sms.classes.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kh.sms.classes.application.PromotionService;
import kh.sms.classes.application.PromotionService.Request;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 학년말 진급 API.
 * Year-end promotion (API-CLS-09): {@code ?dryRun=true} returns the preview (200); without it the plan is checked
 * and a job records the results and creates next year's enrollments (202).
 */
// req: FR-CLS-005, BR-006, BR-007, API-CLS-09
@Tag(name = "11 Classes", description = "Classes, enrollments, teaching assignments, teacher home (API-CLS)")
@RestController
@RequestMapping("/api/v1")
public class PromotionController {

    private final PromotionService promotion;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param promotion promotion service
     */
    public PromotionController(PromotionService promotion) {
        this.promotion = promotion;
    }

    /**
     * 진급 미리보기 / 확정.
     * Preview ({@code dryRun=true}) or confirm the promotion of classes of a school.
     *
     * @param schoolId school
     * @param dryRun   preview only
     * @param request  plan
     * @return the preview (200) or the job (202)
     */
    // req: API-CLS-09
    @PostMapping("/schools/{schoolId}/promotion")
    public ResponseEntity<?> promote(@PathVariable long schoolId,
            @RequestParam(defaultValue = "false") boolean dryRun, @Valid @RequestBody Request request) {
        if (dryRun) {
            return ResponseEntity.ok(promotion.preview(schoolId, request));
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(promotion.confirm(schoolId, request));
    }
}
