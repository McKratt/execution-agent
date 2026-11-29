package ch.poc.agentmonitoring.application.domain.model;

import java.util.Objects;

/**
 * What happened to a {@link Notification}.
 *
 * @param status the outcome
 * @param recipientCount number of recipients the e-mail was (or, in dry-run, would have been)
 *        sent to
 * @param detail short human-readable explanation, safe to show to the LLM (no addresses)
 */
public record NotificationOutcome(Status status, int recipientCount, String detail) {

    public enum Status {
        /** The e-mail was handed over to the SMTP server. */
        SENT,
        /** Dry-run mode: the e-mail was only logged. */
        DRY_RUN,
        /** A notification was already sent for this target within the notification cooldown. */
        SUPPRESSED_COOLDOWN,
        /** No recipient is configured for this target. */
        NO_RECIPIENTS,
        /** The request was invalid (unknown target, empty subject or message...). */
        REJECTED,
        /** The SMTP server refused the e-mail or could not be reached. */
        FAILED
    }

    public NotificationOutcome {
        Objects.requireNonNull(status, "status");
        detail = Objects.requireNonNullElse(detail, "");
    }

    /**
     * @return {@code true} only when the e-mail was actually sent to end users
     */
    public boolean sent() {
        return status == Status.SENT;
    }
}
