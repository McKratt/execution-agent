package ch.poc.remediation.application.port.out;

import ch.poc.remediation.domain.ServiceStatus;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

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

    /**
     * The target could not be used. The reason and the HTTP status (when there is one) are for the audit trail; they
     * are not given to the model.
     */
    record Unavailable(FailureReason reason, @Nullable Integer httpStatus) implements RemediationOutcome {
        public Unavailable {
            Objects.requireNonNull(reason, "reason must not be null");
        }

        public Unavailable(FailureReason reason) {
            this(reason, null);
        }
    }
}
