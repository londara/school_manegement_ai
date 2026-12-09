package kh.sms.communication.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import kh.sms.communication.application.AnnouncementService;
import kh.sms.communication.application.AnnouncementService.Announcement;
import kh.sms.communication.application.AnnouncementService.NewAnnouncement;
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
 * 공지 API (API-COM-01..03).
 * Announcements: for me, the ones I manage, create, edit, remove.
 */
// req: API-COM-01, API-COM-02, API-COM-03, FR-COM-001, BR-063
@Tag(name = "19 Announcements", description = "Announcements to a school, class, district, province or everyone")
@RestController
@RequestMapping("/api/v1/announcements")
public class AnnouncementController {

    /**
     * 공지 작성 요청. 대상은 학급·학교·군·주 중 하나, 또는 없음(전국).
     * New announcement: one target (class, school, district or province) or none (the whole country).
     *
     * @param schoolId     school
     * @param classId      class (inside the school)
     * @param districtId   district
     * @param provinceId   province
     * @param audience     ALL, STAFF, PARENTS or STUDENTS
     * @param title        title
     * @param body         text
     * @param sendTelegram also on Telegram
     */
    public record CreateRequest(Long schoolId, Long classId, Long districtId, Long provinceId,
            @NotBlank String audience, @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 3800) String body, Boolean sendTelegram) {
    }

    /**
     * 공지 수정 요청 (대상은 바꿀 수 없음).
     * Edit request; the target cannot change.
     *
     * @param version  version read
     * @param audience new audience or {@code null}
     * @param title    new title or {@code null}
     * @param body     new text or {@code null}
     */
    public record UpdateRequest(@NotNull Integer version, String audience, @Size(min = 1, max = 200) String title,
            @Size(min = 1, max = 3800) String body) {
    }

    private final AnnouncementService announcements;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param announcements announcements
     */
    public AnnouncementController(AnnouncementService announcements) {
        this.announcements = announcements;
    }

    /**
     * 나에게 온 공지, 또는 {@code view=managed}면 내가 관리하는 공지.
     * Announcements for me, newest first; with {@code view=managed} the ones I may manage.
     *
     * @param view   {@code managed} or empty
     * @param before older than this ID
     * @param limit  page size (default 20, at most 50)
     * @return announcements
     */
    // req: API-COM-01
    @GetMapping
    public List<Announcement> list(@RequestParam(required = false) String view,
            @RequestParam(required = false) Long before, @RequestParam(defaultValue = "20") int limit) {
        return "managed".equals(view) ? announcements.managed(before, limit) : announcements.forMe(before, limit);
    }

    /**
     * 공지 작성.
     * Creates an announcement.
     *
     * @param body values
     * @return 201 with the announcement
     */
    // req: API-COM-02
    @PostMapping
    public ResponseEntity<Announcement> create(@Valid @RequestBody CreateRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(announcements.create(new NewAnnouncement(
                body.schoolId(), body.classId(), body.districtId(), body.provinceId(), body.audience(), body.title(),
                body.body(), Boolean.TRUE.equals(body.sendTelegram()))));
    }

    /**
     * 공지 수정.
     * Edits an announcement.
     *
     * @param id   announcement
     * @param body changes
     * @return the announcement
     */
    // req: API-COM-03
    @PatchMapping("/{id}")
    public Announcement update(@PathVariable long id, @Valid @RequestBody UpdateRequest body) {
        return announcements.update(id, body.version(), body.audience(), body.title(), body.body());
    }

    /**
     * 공지 삭제.
     * Removes an announcement.
     *
     * @param id announcement
     * @return 204
     */
    // req: API-COM-03
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> remove(@PathVariable long id) {
        announcements.remove(id);
        return ResponseEntity.noContent().build();
    }
}
