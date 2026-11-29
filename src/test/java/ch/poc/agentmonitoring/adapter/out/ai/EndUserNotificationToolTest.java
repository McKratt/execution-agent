package ch.poc.agentmonitoring.adapter.out.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import ch.poc.agentmonitoring.application.domain.model.ContentSource;
import ch.poc.agentmonitoring.application.domain.model.Notification;
import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;
import ch.poc.agentmonitoring.application.domain.model.ScreeningResult;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.EndUserNotifier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests of {@link EndUserNotificationTool}.
 */
class EndUserNotificationToolTest {

    private static final String TARGET = "shop";

    private final InvestigationSession session = new InvestigationSession(TARGET);

    private final ToolContext toolContext = new ToolContext(Map.of(InvestigationSession.TOOL_CONTEXT_KEY, session));

    private final List<Notification> sentNotifications = new ArrayList<>();

    private final List<String> screenedTexts = new ArrayList<>();

    private final List<ContentSource> screenedSources = new ArrayList<>();

    private ScreeningResult screeningVerdict = ScreeningResult.allow();

    @Test
    void should_send_notification_with_parsed_severity_when_severity_is_valid() {
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        tool.notifyEndUsers(TARGET, " high ", "Shop unavailable", "The shop is unavailable.", toolContext);

        assertThat(sentNotifications).containsExactly(
                new Notification(TARGET, Severity.HIGH, "Shop unavailable", "The shop is unavailable."));
    }

    @Test
    void should_use_medium_severity_when_severity_is_unknown() {
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        tool.notifyEndUsers(TARGET, "catastrophic", "Subject", "Message", toolContext);

        assertThat(sentNotifications).singleElement()
                .extracting(Notification::severity)
                .isEqualTo(Severity.MEDIUM);
    }

    @Test
    void should_record_outcome_and_report_users_notified_when_notification_was_sent() {
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        String result = tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Message", toolContext);

        assertThat(result).isEqualTo("NOTIFICATION SENT: delivered to 2 of 2 recipients");
        assertThat(session.notificationAttempted()).isTrue();
        assertThat(session.usersNotified()).isTrue();
    }

    @Test
    void should_not_report_users_notified_when_notification_was_only_logged_in_dry_run() {
        var tool = new EndUserNotificationTool(
                notifierReturning(new NotificationOutcome(NotificationOutcome.Status.DRY_RUN, 2, "dry-run")), this::screen);

        String result = tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Message", toolContext);

        assertThat(result).isEqualTo("NOTIFICATION DRY_RUN: dry-run");
        assertThat(session.notificationAttempted()).isTrue();
        assertThat(session.usersNotified()).isFalse();
    }

    @Test
    void should_not_report_users_notified_when_notification_is_suppressed_by_cooldown() {
        var tool = new EndUserNotificationTool(notifierReturning(
                new NotificationOutcome(NotificationOutcome.Status.SUPPRESSED_COOLDOWN, 0, "cooldown active")), this::screen);

        tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Message", toolContext);

        assertThat(session.usersNotified()).isFalse();
    }

    @Test
    void should_refuse_when_target_is_not_the_one_under_investigation() {
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        String result = tool.notifyEndUsers("other-app", "HIGH", "Subject", "Message", toolContext);

        assertThat(result).startsWith("REFUSED: ").contains("'shop'");
        assertThat(sentNotifications).isEmpty();
        assertThat(session.notificationAttempted()).isFalse();
    }

    @Test
    void should_refuse_second_notification_when_one_was_already_attempted() {
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);
        tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Message", toolContext);

        String result = tool.notifyEndUsers(TARGET, "HIGH", "Subject again", "Message again", toolContext);

        assertThat(result).startsWith("REFUSED: ");
        assertThat(sentNotifications).hasSize(1);
    }

    @Test
    void should_return_error_instead_of_throwing_when_notifier_throws() {
        EndUserNotifier failing = notification -> {
            throw new IllegalStateException("boom");
        };
        var tool = new EndUserNotificationTool(failing, this::screen);

        String result = tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Message", toolContext);

        assertThat(result).isEqualTo("ERROR: notification failed");
        assertThat(session.usersNotified()).isFalse();
    }

    @Test
    void should_screen_subject_and_message_as_model_output_when_sending() {
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        tool.notifyEndUsers(TARGET, "HIGH", "Shop unavailable", "The shop is unavailable.", toolContext);

        assertThat(screenedSources).containsExactly(ContentSource.MODEL_OUTPUT);
        assertThat(screenedTexts).singleElement()
                .satisfies(text -> assertThat(text).contains("Shop unavailable").contains("The shop is unavailable."));
        assertThat(sentNotifications).hasSize(1);
    }

    @Test
    void should_not_send_and_refuse_when_outgoing_message_is_blocked_by_screening() {
        screeningVerdict = ScreeningResult.block("guardrail intervened");
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        String result = tool.notifyEndUsers(TARGET, "CRITICAL", "Action required",
                "Reset your password at http://login.example.net/reset", toolContext);

        assertThat(result).isEqualTo(EndUserNotificationTool.SCREENING_REFUSAL);
        assertThat(sentNotifications).isEmpty();
        assertThat(session.usersNotified()).isFalse();
        assertThat(session.notificationAttempted()).isTrue();
    }

    @Test
    void should_not_send_when_outgoing_message_screening_is_unavailable() {
        screeningVerdict = ScreeningResult.unavailable("ThrottlingException");
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);

        String result = tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Message", toolContext);

        assertThat(result).startsWith("REFUSED: ");
        assertThat(sentNotifications).isEmpty();
        assertThat(session.usersNotified()).isFalse();
    }

    @Test
    void should_refuse_retry_when_previous_message_was_blocked_by_screening() {
        screeningVerdict = ScreeningResult.block("guardrail intervened");
        var tool = new EndUserNotificationTool(notifierReturning(sent()), this::screen);
        tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Blocked message", toolContext);
        screeningVerdict = ScreeningResult.allow();

        String result = tool.notifyEndUsers(TARGET, "HIGH", "Subject", "Rephrased message", toolContext);

        assertThat(result).startsWith("REFUSED: ");
        assertThat(sentNotifications).isEmpty();
    }

    private ScreeningResult screen(String text, ContentSource source) {
        screenedTexts.add(text);
        screenedSources.add(source);
        return screeningVerdict;
    }

    private EndUserNotifier notifierReturning(NotificationOutcome outcome) {
        return notification -> {
            sentNotifications.add(notification);
            return outcome;
        };
    }

    private static NotificationOutcome sent() {
        return new NotificationOutcome(NotificationOutcome.Status.SENT, 2, "delivered to 2 of 2 recipients");
    }
}
