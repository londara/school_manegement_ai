package kh.sms.communication.application;

import java.util.Map;
import kh.sms.jobs.JobContext;
import kh.sms.jobs.JobHandler;
import kh.sms.jobs.JobResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 웹훅이 받은 텔레그램 업데이트를 처리하는 작업.
 * Background job for one Telegram update received by the webhook (the webhook answers Telegram at once).
 *
 * <p>Runs with system scope in one transaction: link the chat or answer the command, and queue the reply. A retry
 * is harmless: a used code stays used and the reply has a dedupe key per update.
 */
// req: API-COM-08 ("answer fast, process in the queue"), ADR-006 #8, ADR-010
@Service
public class TelegramUpdateJob implements JobHandler {

    /** Job type. */
    public static final String TYPE = "TELEGRAM_UPDATE";

    private final TelegramBotService bot;
    private final TransactionTemplate tx;

    /**
     * 생성자.
     * Creates the job.
     *
     * @param bot       bot logic
     * @param txManager transaction manager
     */
    public TelegramUpdateJob(TelegramBotService bot, PlatformTransactionManager txManager) {
        this.bot = bot;
        this.tx = new TransactionTemplate(txManager);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        TelegramBotService.Update update = context.payload(TelegramBotService.Update.class);
        if (bot.isCommand(update.text())) {
            // read as the linked parent (their RLS), so no surrounding system transaction (FR-PAR-004)
            bot.answerCommand(update);
        } else {
            tx.executeWithoutResult(s -> bot.handle(update));
        }
        return JobResult.of(Map.of("handled", true));
    }
}
