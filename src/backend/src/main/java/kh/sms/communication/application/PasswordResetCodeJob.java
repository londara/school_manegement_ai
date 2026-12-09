package kh.sms.communication.application;

import java.util.Map;
import kh.sms.auth.application.PasswordResetService;
import kh.sms.communication.notify.MessageKind;
import kh.sms.communication.notify.NotificationRepository;
import kh.sms.communication.notify.NotificationRepository.NewMessage;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobResult;
import kh.sms.shared.i18n.MessageResolver;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비밀번호 재설정 코드를 만들어 텔레그램 큐에 넣는 작업.
 * Background job that makes a password-reset code and queues it to the user's Telegram chat (priority 0).
 *
 * <p>The web request only queues this job, the same way for every username, so neither the answer nor its timing
 * says whether the account exists. The result never records whether a code was sent. The code text is removed
 * from the outbox row once it is sent (secret kind).
 */
// req: FR-AUTH-006, API-AUTH-06, BR-058, ADR-010
@Service
public class PasswordResetCodeJob implements JobHandler {

    private final PasswordResetService resets;
    private final NotificationRepository outbox;
    private final MessageResolver messages;
    private final TransactionTemplate tx;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param resets    password reset rules
     * @param outbox    outgoing messages
     * @param messages  message texts
     * @param txManager transaction manager
     */
    public PasswordResetCodeJob(PasswordResetService resets, NotificationRepository outbox, MessageResolver messages,
            PlatformTransactionManager txManager) {
        this.resets = resets;
        this.outbox = outbox;
        this.messages = messages;
        this.tx = new TransactionTemplate(txManager);
    }

    @Override
    public String type() {
        return PasswordResetService.JOB_TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        PasswordResetService.CodeRequest request = context.payload(PasswordResetService.CodeRequest.class);
        tx.executeWithoutResult(s -> {
            PasswordResetService.IssuedCode c = resets.issue(request.username());
            if (c == null) {
                return;
            }
            String text = messages.resolve("telegram.resetCode", Map.of("code", c.code()),
                    PasswordResetService.locale(c.language()));
            outbox.queueTelegram(new NewMessage(c.userId(), c.chatId(), c.bot(), MessageKind.PASSWORD_RESET_CODE,
                    text, "verification_codes", c.codeId(), "PWR:" + c.codeId(), null));
        });
        // the result is the same either way: it is readable by staff and must not reveal accounts
        return JobResult.of(Map.of("handled", true));
    }
}
