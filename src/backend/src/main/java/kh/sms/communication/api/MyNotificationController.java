package kh.sms.communication.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import kh.sms.communication.application.MyNotificationService;
import kh.sms.communication.application.MyNotificationService.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 앱 알림 (API-COM-04/05).
 * My in-app notifications: list and mark read.
 */
// req: API-COM-04, API-COM-05, FR-COM-002
@Tag(name = "20 Notifications", description = "My in-app notifications (the bell)")
@RestController
@RequestMapping("/api/v1/me/notifications")
public class MyNotificationController {

    /**
     * 읽음 요청: ID 목록 또는 전부.
     * Mark-read request: IDs, or everything.
     *
     * @param ids IDs
     * @param all everything (also the announcements)
     * @param announcements only the announcements were seen (the "for me" list was opened)
     */
    public record ReadRequest(@Size(max = 200) List<Long> ids, Boolean all, Boolean announcements) {
    }

    private final MyNotificationService notifications;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param notifications my notifications
     */
    public MyNotificationController(MyNotificationService notifications) {
        this.notifications = notifications;
    }

    /**
     * 내 알림.
     * My notifications, newest first, with unread counts (never cached).
     *
     * @param before older than this ID
     * @param limit  page size (default 20, at most 50)
     * @return the page
     */
    // req: API-COM-04
    @GetMapping
    public ResponseEntity<Page> list(@RequestParam(required = false) Long before,
            @RequestParam(defaultValue = "20") int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(notifications.list(before, limit));
    }

    /**
     * 읽음 표시.
     * Marks notifications read.
     *
     * @param body IDs or all
     * @return 204
     */
    // req: API-COM-05
    @PostMapping("/read")
    public ResponseEntity<Void> read(@Valid @RequestBody ReadRequest body) {
        notifications.markRead(body.ids(), Boolean.TRUE.equals(body.all()), Boolean.TRUE.equals(body.announcements()));
        return ResponseEntity.noContent().build();
    }
}
