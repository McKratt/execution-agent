package ch.poc.remediation.application.service;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationPolicy;
import ch.poc.remediation.domain.ServiceName;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Checks shared by every use case, in a fixed order: rate limit (every call counts, refused ones too), then
 * authorization (so that an unauthorized caller learns nothing about the services), then the service name
 * (format, then allowlist).
 */
public class CallAdmission {

    /** The call may go on, for this validated service. */
    record Admitted(ServiceName service) implements Admission {
    }

    /** The call stops here with {@code outcome}; {@code service} is set only when its name was well formed. */
    record Refused(Outcome outcome, @Nullable ServiceName service) implements Admission {
    }

    sealed interface Admission permits Admitted, Refused {
    }

    private final RemediationPolicy policy;
    private final Set<ServiceName> allowedServices;
    private final SlidingWindowRateLimiter rateLimiter;

    public CallAdmission(RemediationPolicy policy, Set<ServiceName> allowedServices,
            SlidingWindowRateLimiter rateLimiter) {
        this.policy = policy;
        this.allowedServices = Set.copyOf(allowedServices);
        this.rateLimiter = rateLimiter;
    }

    Admission admit(Caller caller, ActionKind action, @Nullable String rawService) {
        if (!rateLimiter.tryAcquire(caller.subject())) {
            return new Refused(Outcome.RATE_LIMITED, null);
        }
        if (!policy.permits(caller, action)) {
            return new Refused(Outcome.DENIED, null);
        }
        var service = ServiceName.parse(rawService);
        if (service.isEmpty()) {
            return new Refused(Outcome.INVALID_INPUT, null);
        }
        if (!allowedServices.contains(service.get())) {
            return new Refused(Outcome.UNKNOWN_SERVICE, service.get());
        }
        return new Admitted(service.get());
    }

    boolean acceptsReplicas(int replicas) {
        return policy.acceptsReplicas(replicas);
    }
}
