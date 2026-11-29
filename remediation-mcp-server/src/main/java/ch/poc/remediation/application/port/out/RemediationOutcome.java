package ch.poc.remediation.application.port.out;

import ch.poc.remediation.domain.ServiceStatus;
import java.util.Objects;

/**
 * What the target service adapter reports. Closed set: no exception, no text from the target.
 */
public sealed interface RemediationOutcome {

    /** The status was read. */
    record StatusRead(ServiceStatus status) implements RemediationOutcome {
        public StatusRead {
            Objects.requireNonNull(status, "status must not be null");
        }
    }

    /** The target accepted the change. */
    record Accepted() implements RemediationOutcome {
    }

    /** Dry run: every step but the change succeeded. */
    record DryRunCompleted() implements RemediationOutcome {
    }

    /** The target could not be reached for any reason (identity, token exchange, network, answer). */
    record Unavailable() implements RemediationOutcome {
    }
}
