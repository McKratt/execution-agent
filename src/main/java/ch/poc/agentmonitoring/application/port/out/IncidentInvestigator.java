package ch.poc.agentmonitoring.application.port.out;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;

/**
 * Analyses an anomaly (AI agent) and proposes a fix. It may read more data from the target and
 * warn end users through its tools, but never executes a fix.
 */
public interface IncidentInvestigator {

    /**
     * Must not throw: failures are reported with {@code IncidentReport.withoutAiAnalysis(...)}
     * and a status of {@code FAILED} or {@code BLOCKED_BY_GUARDRAIL}.
     *
     * @param target the target concerned (its recipient e-mails must not be sent to the LLM)
     * @param anomaly the deterministic anomaly to investigate
     * @return the report, never {@code null}
     */
    IncidentReport investigate(MonitoredTarget target, Anomaly anomaly);
}
