package ch.poc.remediation.application.port.in;

/** Write use case: restart, clear the cache of, or scale a service. */
public interface ServiceRemediation {

    RemediationResult remediate(RemediationCommand command);
}
