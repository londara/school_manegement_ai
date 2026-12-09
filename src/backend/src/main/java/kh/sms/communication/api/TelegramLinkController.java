package kh.sms.communication.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import kh.sms.communication.application.TelegramLinkService;
import kh.sms.communication.application.TelegramLinkService.LinkCode;
import kh.sms.communication.application.TelegramLinkService.LinkStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 텔레그램 연결 (API-COM-06/07).
 * My Telegram link: state, a new link code, unlink.
 */
// req: API-COM-06, API-COM-07, FR-PAR-001
@Tag(name = "18 Telegram", description = "Link my account to the school's Telegram bot")
@RestController
@RequestMapping("/api/v1/me/telegram")
public class TelegramLinkController {

    private final TelegramLinkService links;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param links Telegram linking
     */
    public TelegramLinkController(TelegramLinkService links) {
        this.links = links;
    }

    /**
     * 내 연결 상태.
     * My link state.
     *
     * @return linked or not, and the bot
     */
    @GetMapping
    public LinkStatus status() {
        return links.status();
    }

    /**
     * 연결 코드 만들기 (10분, 1회용). 이전 코드는 무효.
     * Makes a 6-digit link code (10 minutes, single use); the older one stops working.
     *
     * @return 201 with the code (never cached)
     */
    // req: API-COM-06
    @PostMapping("/link-code")
    public ResponseEntity<LinkCode> linkCode() {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(links.codeForMe());
    }

    /**
     * 연결 해제.
     * Unlinks my Telegram.
     *
     * @return 204
     */
    // req: API-COM-07
    @DeleteMapping
    public ResponseEntity<Void> unlink() {
        links.unlinkMe();
        return ResponseEntity.noContent().build();
    }
}
