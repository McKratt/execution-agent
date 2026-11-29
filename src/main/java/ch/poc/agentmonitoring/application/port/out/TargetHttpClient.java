package ch.poc.agentmonitoring.application.port.out;

import ch.poc.agentmonitoring.application.domain.model.FetchResult;

/**
 * Read-only HTTP GET on a configured target on behalf of the AI agent.
 * <p>
 * Security contract: the base URL and the HTTP Basic credentials come only from configuration;
 * the path must be accepted by {@code MonitoredTarget.isPathAllowed(String)}; only GET is
 * possible; redirects are not followed; the body is capped. The returned body is untrusted.
 */
public interface TargetHttpClient {

    /**
     * Never throws: unknown targets, refused paths and network errors are reported in the result.
     *
     * @param targetName name of a configured target
     * @param relativePath path relative to the target base URL (for example {@code /actuator/health})
     * @return the result, never {@code null}
     */
    FetchResult get(String targetName, String relativePath);
}
