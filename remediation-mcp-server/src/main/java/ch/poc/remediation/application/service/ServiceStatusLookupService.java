package ch.poc.remediation.application.service;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.RemediationResult;
import ch.poc.remediation.application.port.in.ServiceStatusLookup;
import ch.poc.remediation.application.port.in.StatusQuery;
import ch.poc.remediation.application.port.out.AuditEvent;
import ch.poc.remediation.application.port.out.AuditEvent.Downstream;
import ch.poc.remediation.application.port.out.AuditTrail;
import ch.poc.remediation.application.port.out.FailureReason;
import ch.poc.remediation.application.port.out.RemediationOutcome;
import ch.poc.remediation.application.port.out.RemediationTarget;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.ServiceName;
import java.time.Clock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs the read use case. The status is always read for real, also when dry-run is on. */
public class ServiceStatusLookupService implements ServiceStatusLookup {

    private static final Logger log = LoggerFactory.getLogger(ServiceStatusLookupService.class);

    private final RemediationTarget target;
    private final AuditTrail auditTrail;
    private final CallAdmission admission;
    private final Clock clock;

    public ServiceStatusLookupService(RemediationTarget target, AuditTrail auditTrail, CallAdmission admission,
            Clock clock) {
        this.target = target;
        this.auditTrail = auditTrail;
        this.admission = admission;
        this.clock = clock;
    }

    @Override
    public RemediationResult statusOf(StatusQuery query) {
        var caller = query.caller();
        return switch (admission.admit(caller, ActionKind.STATUS, query.service())) {
            case CallAdmission.Refused refused -> {
                audit(caller, refused.service(), refused.outcome(), Downstream.NOT_CALLED);
                yield RemediationResult.of(refused.outcome());
            }
            case CallAdmission.Admitted admitted -> read(caller, admitted.service());
        };
    }

    private RemediationResult read(Caller caller, ServiceName service) {
        return switch (target.fetchStatus(caller, service)) {
            case RemediationOutcome.StatusRead read -> {
                audit(caller, service, Outcome.DONE, Downstream.STATUS_READ);
                yield new RemediationResult(Outcome.DONE, read.status().state(), read.status().replicas());
            }
            case RemediationOutcome.Unavailable unavailable -> {
                audit(caller, service, Outcome.UPSTREAM_UNAVAILABLE, Downstream.UNAVAILABLE, unavailable);
                yield RemediationResult.of(Outcome.UPSTREAM_UNAVAILABLE);
            }
            default -> {
                audit(caller, service, Outcome.UPSTREAM_UNAVAILABLE, Downstream.UNAVAILABLE,
                        new RemediationOutcome.Unavailable(FailureReason.UNEXPECTED));
                yield RemediationResult.of(Outcome.UPSTREAM_UNAVAILABLE);
            }
        };
    }

    private void audit(Caller caller, @Nullable ServiceName service, Outcome decision, Downstream downstream) {
        audit(caller, service, decision, downstream, null);
    }

    private void audit(Caller caller, @Nullable ServiceName service, Outcome decision, Downstream downstream,
            RemediationOutcome.@Nullable Unavailable unavailable) {
        try {
            auditTrail.record(new AuditEvent(clock.instant(), caller, ActionKind.STATUS, service, null, decision,
                    downstream, unavailable == null ? null : unavailable.reason(),
                    unavailable == null ? null : unavailable.httpStatus()));
        } catch (RuntimeException failure) {
            log.error("Audit trail failed ({})", failure.getClass().getSimpleName());
        }
    }
}
