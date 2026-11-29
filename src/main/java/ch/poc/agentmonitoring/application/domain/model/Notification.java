package ch.poc.agentmonitoring.application.domain.model;

import java.util.Objects;

/**
 * A warning to the end users of a target. Recipients are NOT part of the notification: the
 * notifier resolves them from configuration for {@code targetName}, so the LLM can never choose
 * an address.
 *
 * @param targetName the target whose users must be warned
 * @param severity severity of the incident
 * @param subject e-mail subject (plain text; length is capped by the notifier)
 * @param message e-mail body (plain text; length is capped by the notifier)
 */
public record Notification(String targetName, Severity severity, String subject, String message) {

    public Notification {
        Objects.requireNonNull(targetName, "targetName");
        Objects.requireNonNull(severity, "severity");
        subject = Objects.requireNonNullElse(subject, "");
        message = Objects.requireNonNullElse(message, "");
    }
}
