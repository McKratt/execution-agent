package ch.poc.remediation.application.service;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.RemediationCommand;
import ch.poc.remediation.application.port.in.RemediationResult;
import ch.poc.remediation.application.port.in.ServiceRemediation;
import ch.poc.remediation.application.port.out.AuditEvent;
import ch.poc.remediation.application.port.out.AuditEvent.Downstream;
import ch.poc.remediation.application.port.out.AuditTrail;
import ch.poc.remediation.application.port.out.FailureReason;
import ch.poc.remediation.application.port.out.ExecutionMode;
import ch.poc.remediation.application.port.out.RemediationOutcome;
import ch.poc.remediation.application.port.out.RemediationTarget;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import ch.poc.remediation.domain.ServiceName;
import java.time.Clock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the write use case. The order is: admission (rate limit, authorization, service), replica bounds, cooldown,
 * then the call to the target. Dry-run is a deployment setting, never a parameter of the command: when it is on,
 * everything runs but the call that changes the target service.
 */
public class ServiceRemediationService implements ServiceRemediation {

    private static final Logger log = LoggerFactory.getLogger(ServiceRemediationService.class);

    private final RemediationTarget target;
    private final AuditTrail auditTrail;
    private final CallAdmission admission;
    private final CooldownGuard cooldownGuard;
    private final boolean dryRun;
    private final Clock clock;

    public ServiceRemediationService(RemediationTarget target, AuditTrail auditTrail, CallAdmission admission,
            CooldownGuard cooldownGuard, boolean dryRun, Clock clock) {
        this.target = target;
        this.auditTrail = auditTrail;
        this.admission = admission;
        this.cooldownGuard = cooldownGuard;
        this.dryRun = dryRun;
        this.clock = clock;
    }

    @Override
    public RemediationResult remediate(RemediationCommand command) {
        var caller = command.caller();
        var action = command.action();
        var admitted = admission.admit(caller, action.kind(), command.service());
        if (admitted instanceof CallAdmission.Refused refused) {
            return refuse(caller, action, refused.service(), refused.outcome());
        }
        var service = ((CallAdmission.Admitted) admitted).service();
        if (action instanceof RemediationAction.Scale scale && !admission.acceptsReplicas(scale.replicas())) {
            return refuse(caller, action, service, Outcome.INVALID_INPUT);
        }
        if (!cooldownGuard.tryAcquire(caller.subject(), action.kind(), service)) {
            return refuse(caller, action, service, Outcome.COOLDOWN);
        }
        var mode = dryRun ? ExecutionMode.DRY_RUN : ExecutionMode.EXECUTE;
        var replicas = action instanceof RemediationAction.Scale scale ? Integer.valueOf(scale.replicas()) : null;
        return switch (target.execute(caller, service, action, mode)) {
            case RemediationOutcome.Accepted accepted -> {
                audit(caller, action, service, replicas, Outcome.DONE, Downstream.ACCEPTED);
                yield new RemediationResult(Outcome.DONE, null, replicas);
            }
            case RemediationOutcome.DryRunCompleted completed -> {
                audit(caller, action, service, replicas, Outcome.DRY_RUN, Downstream.DRY_RUN);
                yield new RemediationResult(Outcome.DRY_RUN, null, replicas);
            }
            case RemediationOutcome.Unavailable unavailable -> {
                audit(caller, action, service, replicas, Outcome.UPSTREAM_UNAVAILABLE, Downstream.UNAVAILABLE,
                        unavailable);
                yield RemediationResult.of(Outcome.UPSTREAM_UNAVAILABLE);
            }
            default -> {
                audit(caller, action, service, replicas, Outcome.UPSTREAM_UNAVAILABLE, Downstream.UNAVAILABLE,
                        new RemediationOutcome.Unavailable(FailureReason.UNEXPECTED));
                yield RemediationResult.of(Outcome.UPSTREAM_UNAVAILABLE);
            }
        };
    }

    private RemediationResult refuse(Caller caller, RemediationAction action, @Nullable ServiceName service,
            Outcome outcome) {
        Integer replicas = action instanceof RemediationAction.Scale scale && service != null
                ? Integer.valueOf(scale.replicas()) : null;
        audit(caller, action, service, replicas, outcome, Downstream.NOT_CALLED);
        return RemediationResult.of(outcome);
    }

    private void audit(Caller caller, RemediationAction action, @Nullable ServiceName service,
            @Nullable Integer replicas, Outcome decision, Downstream downstream) {
        audit(caller, action, service, replicas, decision, downstream, null);
    }

    private void audit(Caller caller, RemediationAction action, @Nullable ServiceName service,
            @Nullable Integer replicas, Outcome decision, Downstream downstream,
            RemediationOutcome.@Nullable Unavailable unavailable) {
        try {
            auditTrail.record(new AuditEvent(clock.instant(), caller, action.kind(), service, replicas, decision,
                    downstream, unavailable == null ? null : unavailable.reason(),
                    unavailable == null ? null : unavailable.httpStatus()));
        } catch (RuntimeException failure) {
            log.error("Audit trail failed ({})", failure.getClass().getSimpleName());
        }
    }
}
