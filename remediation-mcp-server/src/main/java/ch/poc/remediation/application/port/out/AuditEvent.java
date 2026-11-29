package ch.poc.remediation.application.port.out;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.ServiceName;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One decision, for the audit trail. Holds validated values only: {@code service} is empty when the requested name
 * was malformed, and nothing here is a token, a secret or a body returned by the target.
 */
public record AuditEvent(Instant at, Caller caller, ActionKind action, @Nullable ServiceName service,
        @Nullable Integer replicas, Outcome decision, Downstream downstream) {

    /** What happened on the target side. */
    public enum Downstream {
        NOT_CALLED,
        STATUS_READ,
        ACCEPTED,
        DRY_RUN,
        UNAVAILABLE
    }
}
