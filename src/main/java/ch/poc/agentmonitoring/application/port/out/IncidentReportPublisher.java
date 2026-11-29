package ch.poc.agentmonitoring.application.port.out;

import ch.poc.agentmonitoring.application.domain.model.IncidentReport;

/**
 * Makes an incident report visible to operators (structured log, metrics...).
 */
public interface IncidentReportPublisher {

    void publish(IncidentReport report);
}
