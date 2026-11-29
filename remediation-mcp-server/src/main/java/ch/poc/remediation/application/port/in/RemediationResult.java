package ch.poc.remediation.application.port.in;

import ch.poc.remediation.domain.ServiceState;
import org.jspecify.annotations.Nullable;

/**
 * Answer of a use case. Built only from enums and numbers decided by the application: no text coming from the
 * target service and no echo of the caller's input.
 */
public record RemediationResult(Outcome outcome, @Nullable ServiceState state, @Nullable Integer replicas) {

    public static RemediationResult of(Outcome outcome) {
        return new RemediationResult(outcome, null, null);
    }
}
