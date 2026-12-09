package kh.sms.communication.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kh.sms.auth.infrastructure.AccountRepository;
import kh.sms.communication.notify.MessageKind;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.communication.notify.NotificationRepository.NewMessage;
import kh.sms.family.application.FamilyService;
import kh.sms.shared.db.SystemScope;
import kh.sms.shared.i18n.KhmerDigits;
import kh.sms.shared.i18n.MessageResolver;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.RoleCatalogService;
import kh.sms.shared.security.RoleGrant;
import kh.sms.shared.security.RunAs;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 봇이 받은 메시지 처리: 연결 코드, 명령, 도움말.
 * Handles a message sent to the bot: a link code, a command, or anything else (help). Runs in the webhook job
 * (system scope). Every answer is queued as a reply in the outbox (priority 0), once per Telegram update.
 */
// req: API-COM-08, FR-PAR-001, FR-PAR-004, ADR-010
@Service
public class TelegramBotService {

    /** "/start 12345678" (from a t.me link) or the 8 digits alone; Khmer digits are accepted too (review F1). */
    private static final Pattern CODE = Pattern.compile("^(?:/start(?:@\\w+)?\\s+)?(\\d{8})$");
    private static final Locale KHMER = KhmerDigits.KHMER;
    /** "/attendance" or "/results", optionally "@botname" (group-style mention). */
    private static final Pattern COMMAND = Pattern.compile("^/(attendance|results)(?:@\\w+)?$",
            Pattern.CASE_INSENSITIVE);

    /**
     * 텔레그램 업데이트 (필요한 부분만).
     * The part of a Telegram update the bot uses.
     *
     * @param bot      bot number
     * @param updateId Telegram's update ID (each update is answered once)
     * @param chatId   private chat
     * @param text     message text (at most 64 characters kept)
     */
    public record Update(int bot, long updateId, long chatId, String text) {
    }

    private final TelegramLinkService links;
    private final NotificationRepository outbox;
    private final MessageResolver messages;
    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final RoleCatalogService catalog;
    private final FamilyService family;
    private final TransactionTemplate tx;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param links     Telegram linking
     * @param outbox    outgoing messages
     * @param messages  message texts
     * @param jdbc      JDBC client
     * @param accounts  accounts (roles of the linked user)
     * @param catalog   role catalog (permissions)
     * @param family    family data (read as the linked parent)
     * @param txManager transaction manager
     */
    public TelegramBotService(TelegramLinkService links, NotificationRepository outbox, MessageResolver messages,
            JdbcClient jdbc, AccountRepository accounts, RoleCatalogService catalog, FamilyService family,
            PlatformTransactionManager txManager) {
        this.links = links;
        this.outbox = outbox;
        this.messages = messages;
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.catalog = catalog;
        this.family = family;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * 업데이트 하나를 처리하고 답을 큐에 넣는다 (호출자의 시스템 트랜잭션 안).
     * Handles one update and queues the answer, inside the caller's system transaction.
     *
     * @param update the update
     */
    // req: API-COM-08
    @Transactional(propagation = Propagation.MANDATORY)
    public void handle(Update update) {
        String text = update.text() == null ? "" : KhmerDigits.toWestern(update.text().strip());
        Matcher code = CODE.matcher(text);
        if (code.matches()) {
            TelegramLinkService.LinkResult r = links.linkChat(update.bot(), update.chatId(), code.group(1));
            Locale locale = locale(r.language());
            String answer = switch (r.outcome()) {
                case "LINKED" -> messages.resolve("telegram.linked", Map.of("name", r.displayName()), locale);
                case "ALREADY_LINKED" -> messages.resolve("telegram.alreadyLinked", Map.of(), locale);
                default -> messages.resolve("error." + r.outcome(), Map.of(), locale);
            };
            reply(update, "LINKED".equals(r.outcome()) ? MessageKind.TELEGRAM_LINKED : MessageKind.BOT_REPLY, answer);
            if (r.replaced() != null && r.replaced() != update.chatId()) {
                // the chat this account was linked to before is told (security review F1 / F4: never silently)
                outbox.queueTelegram(new NewMessage(null, r.replaced(), update.bot(), MessageKind.BOT_REPLY,
                        messages.resolve("telegram.linkReplaced", Map.of(), locale), "TELEGRAM_UPDATE",
                        update.updateId(), "TGU:" + update.bot() + ":" + update.updateId() + ":old", null));
            }
            return;
        }
        reply(update, MessageKind.BOT_REPLY, messages.resolve("telegram.help", Map.of(), KHMER));
    }

    private void reply(Update update, MessageKind kind, String text) {
        reply(update, kind, text, "");
    }

    private void reply(Update update, MessageKind kind, String text, String part) {
        outbox.queueTelegram(new NewMessage(null, update.chatId(), update.bot(), kind, text, "TELEGRAM_UPDATE",
                update.updateId(), "TGU:" + update.bot() + ":" + update.updateId() + part, null));
    }

    /**
     * 질문 명령인지 ({@code /attendance}, {@code /results}).
     * Tells whether the text is a question command; those are answered by {@link #answerCommand(Update)} outside
     * the job's system transaction.
     *
     * @param text message text
     * @return {@code true} for {@code /attendance} or {@code /results}
     */
    // req: FR-PAR-004
    public boolean isCommand(String text) {
        return text != null && COMMAND.matcher(text.strip()).matches();
    }

    /**
     * 질문 명령에 답한다: 연결된 부모 본인의 자녀만, 공개된 결과만 (부모 권한과 RLS로 읽음).
     * Answers {@code /attendance} or {@code /results}. The chat must be linked; the data is read <b>as the linked
     * parent</b> (their permission checks and row-level security, the cached family summary), so the bot can never
     * show another family's child or an unpublished result. One answer per child. Call outside any transaction.
     *
     * @param update the update
     */
    // req: FR-PAR-004, API-PAR-02, BR-039, TM-017
    public void answerCommand(Update update) {
        Matcher m = COMMAND.matcher(update.text().strip());
        if (!m.matches()) {
            throw new IllegalArgumentException("not a command");
        }
        boolean results = "results".equalsIgnoreCase(m.group(1));
        record Linked(long userId, String language) {
        }
        Linked linked = SystemScope.run(() -> tx.execute(s -> jdbc.sql(
                        "select id, preferred_language from users where telegram_chat_id = ? and is_active")
                .param(update.chatId()).query((rs, n) -> new Linked(rs.getLong(1), rs.getString(2))).optional()
                .orElse(null)));
        if (linked == null) {
            queue(update, List.of(messages.resolve("telegram.linkFirst", Map.of(), KHMER)));
            return;
        }
        Locale locale = locale(linked.language());
        CurrentUser user = SystemScope.run(() -> tx.execute(s -> {
            List<RoleGrant> roles = accounts.roles(linked.userId());
            return new CurrentUser(linked.userId(), null, roles, catalog.load().permissionsOf(roles), false, null);
        }));
        if (user == null || !user.hasRole("PARENT")) {
            queue(update, List.of(messages.resolve("telegram.parentsOnly", Map.of(), locale)));
            return;
        }
        List<String> answers = RunAs.run(user, () -> {
            List<FamilyService.Child> children = family.children();
            List<String> out = new ArrayList<>();
            for (FamilyService.Child child : children) {
                FamilyService.Summary summary = family.summary(Long.parseLong(child.studentId()));
                out.add(results ? resultAnswer(child, summary.latestResult(), locale)
                        : attendanceAnswer(child, summary, locale));
            }
            return out;
        });
        queue(update, answers.isEmpty() ? List.of(messages.resolve("telegram.noChildren", Map.of(), locale))
                : answers);
    }

    private String attendanceAnswer(FamilyService.Child child, FamilyService.Summary s, Locale locale) {
        return messages.resolve("telegram.attendanceChild", Map.of("child", name(child, locale),
                "month", KhmerDigits.isKhmer(locale) ? KhmerDigits.toKhmer(s.month()) : s.month(),
                "permission", s.absences().permission(), "noPermission", s.absences().noPermission(),
                "late", s.absences().late()), locale);
    }

    private String resultAnswer(FamilyService.Child child, FamilyService.Latest r, Locale locale) {
        if (r == null) {
            return messages.resolve("telegram.noResults", Map.of("child", name(child, locale)), locale);
        }
        boolean english = !KhmerDigits.isKhmer(locale);
        String title = switch (r.resultType()) {
            case PERIOD -> english ? r.nameEn() : r.nameKh();
            case SEMESTER -> english ? "Semester " + r.semester()
                    : "ឆមាសទី " + KhmerDigits.toKhmer(String.valueOf(r.semester()));
            case YEAR -> english ? "Year result" : "លទ្ធផលប្រចាំឆ្នាំ";
        };
        Map<String, Object> args = new java.util.HashMap<>();
        args.put("child", name(child, locale));
        args.put("title", title);
        args.put("average", r.average());
        args.put("rank", r.rank());
        args.put("classSize", r.classSize());
        args.put("mention", english ? r.mentionEn() : r.mentionKh());
        return messages.resolve("telegram.resultsChild", args, locale);
    }

    private static String name(FamilyService.Child child, Locale locale) {
        return !KhmerDigits.isKhmer(locale) && child.nameLatin() != null ? child.nameLatin() : child.nameKh();
    }

    /** Queues the answers (system scope, own transaction): one message per child, in order. */
    private void queue(Update update, List<String> texts) {
        SystemScope.run(() -> tx.execute(s -> {
            for (int i = 0; i < texts.size(); i++) {
                reply(update, MessageKind.BOT_REPLY, texts.get(i), i == 0 ? "" : ":" + i);
            }
            return null;
        }));
    }

    /** Khmer unless the user chose English (an unknown chat gets Khmer: most parents read Khmer best). */
    private static Locale locale(String language) {
        return "en".equals(language) ? Locale.ENGLISH : KHMER;
    }
}
