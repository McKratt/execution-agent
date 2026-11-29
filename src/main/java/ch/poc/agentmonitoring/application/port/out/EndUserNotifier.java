package ch.poc.agentmonitoring.application.port.out;

import ch.poc.agentmonitoring.application.domain.model.Notification;
import ch.poc.agentmonitoring.application.domain.model.NotificationOutcome;

/**
 * Warns the end users of a target. Recipients are resolved from configuration for the
 * notification's target only; length caps, plain-text body, automated-agent footer, per-target
 * cooldown and dry-run mode are the implementation's responsibility.
 */
public interface EndUserNotifier {

    /**
     * Never throws: every outcome, including SMTP failures, is reported in the result.
     *
     * @param notification the notification to send
     * @return the outcome, never {@code null}
     */
    NotificationOutcome send(Notification notification);
}
