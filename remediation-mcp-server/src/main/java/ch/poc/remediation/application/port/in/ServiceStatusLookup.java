package ch.poc.remediation.application.port.in;

/** Read use case: the status of a service. */
public interface ServiceStatusLookup {

    RemediationResult statusOf(StatusQuery query);
}
