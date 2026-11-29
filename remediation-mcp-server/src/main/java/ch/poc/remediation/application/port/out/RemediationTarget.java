package ch.poc.remediation.application.port.out;

import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import ch.poc.remediation.domain.ServiceName;

/**
 * The third-party service on which the remediation is applied, seen from the application. Implementations never
 * throw: every failure is {@link RemediationOutcome.Unavailable}. They act on behalf of {@code caller} and must
 * fail closed when they cannot prove that identity.
 */
public interface RemediationTarget {

    RemediationOutcome fetchStatus(Caller caller, ServiceName service);

    RemediationOutcome execute(Caller caller, ServiceName service, RemediationAction action, ExecutionMode mode);
}
