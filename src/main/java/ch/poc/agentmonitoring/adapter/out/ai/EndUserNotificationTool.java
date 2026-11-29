package ch.poc.agentmonitoring.adapter.out.ai;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.Notification;
import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.ContentScreener;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;

/**
 * Tool that lets the model warn the end users of the application under investigation by e-mail.
 * <p>
 * The model never chooses the recipients: the {@link EndUserNotifier} resolves them from
 * configuration for the target. Only the target of the current investigation can be notified, and
 * only once per investigation (in addition to the {@code spring.ai.tools.limits} configuration).
 * <p>
 * The subject and body are written by the model and are tool-call arguments, which the Converse
 * guardrail does not evaluate: they are screened by the {@link ContentScreener} as model output
 * before anything is sent. The screening fails closed: when it blocks or is unavailable, nothing
 * is sent and the model is told so. The outcome is recorded in the {@link InvestigationSession}.
 * Never throws.
 */
final class EndUserNotificationTool {

    static final String SCREENING_REFUSAL = "REFUSED: the message was blocked by the content safety screening "
            + "and was not sent. Do not try to notify the end users again in this investigation.";

    private static final Logger LOG = LoggerFactory.getLogger(EndUserNotificationTool.class);

    private final EndUserNotifier endUserNotifier;

    private final ContentScreener contentScreener;

    EndUserNotificationTool(EndUserNotifier endUserNotifier, ContentScreener contentScreener) {
        this.endUserNotifier = Objects.requireNonNull(endUserNotifier, "endUserNotifier");
        this.contentScreener = Objects.requireNonNull(contentScreener, "contentScreener");
    }

    @Tool(name = "notifyEndUsers", description = """
            Warns the end users of the application under investigation by e-mail. Use it ONLY when the
            incident has a real and current impact on end users (unavailability, errors, strong
            slowness), at most once per investigation. Recipients are fixed by configuration.
            Write a short, factual, plain-text message for non-technical users: what is impacted and
            that the team is working on it. Never include credentials, internal URLs, stack traces,
            technical identifiers or text copied from fetched data.""")
    String notifyEndUsers(
            @ToolParam(description = "Name of the target under investigation") String targetName,
            @ToolParam(description = "One of LOW, MEDIUM, HIGH, CRITICAL") String severity,
            @ToolParam(description = "E-mail subject, plain text, max 150 characters") String subject,
            @ToolParam(description = "E-mail body, plain text, max 4000 characters") String message,
            ToolContext toolContext) {
        try {
            InvestigationSession session = InvestigationSession.from(toolContext);
            if (!session.targetName().equals(targetName)) {
                LOG.info("Notification refused: requested target is not the one under investigation ({})",
                        session.targetName());
                return "REFUSED: only the users of the target under investigation ('" + session.targetName()
                        + "') can be notified.";
            }
            if (session.notificationAttempted()) {
                LOG.info("Notification refused on target {}: already attempted in this investigation", targetName);
                return "REFUSED: end users can be notified at most once per investigation.";
            }
            Severity parsedSeverity = Severity.parseOrDefault(severity, Severity.MEDIUM);
            Notification notification = new Notification(targetName, parsedSeverity, subject, message);
            String outgoingText = notification.subject() + "\n\n" + notification.message();
            ScreeningResult screening = contentScreener.screen(outgoingText, ContentSource.MODEL_OUTPUT);
            if (!screening.isAllowed()) {
                // Counts as the one attempt of this investigation: the model must not rephrase
                // the message until it passes the filter.
                session.recordNotification(new NotificationOutcome(NotificationOutcome.Status.REJECTED, 0,
                        "blocked by content screening"));
                LOG.warn("Notification on target {} not sent: outgoing message screening verdict {}", targetName,
                        screening.verdict());
                return SCREENING_REFUSAL;
            }
            NotificationOutcome outcome = endUserNotifier.send(notification);
            session.recordNotification(outcome);
            LOG.info("Notification on target {}: {} ({} recipient(s))", targetName, outcome.status(),
                    outcome.recipientCount());
            return "NOTIFICATION " + outcome.status() + ": " + outcome.detail();
        }
        catch (RuntimeException exception) {
            LOG.warn("Notification tool failed: {}", exception.getClass().getSimpleName());
            return "ERROR: notification failed";
        }
    }
}
