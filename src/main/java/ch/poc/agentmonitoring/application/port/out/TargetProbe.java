package ch.poc.agentmonitoring.application.port.out;

import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;

/**
 * Performs the deterministic HTTP GET of one check path of a target (HTTP Basic credentials,
 * timeouts and body size cap are adapter configuration).
 */
public interface TargetProbe {

    /**
     * Never throws for network problems: they are reported in {@link ProbeResult#transportError()}.
     *
     * @param target the target to probe
     * @param checkPath one of {@link MonitoredTarget#checkPaths()}
     * @return the raw result, never {@code null}
     */
    ProbeResult probe(MonitoredTarget target, String checkPath);
}
