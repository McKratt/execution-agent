package ch.poc.agentmonitoring.config;

import java.util.List;

import ch.poc.agentmonitoring.application.domain.model.CheckPolicy;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;

/**
 * Maps the bound {@link MonitoringProperties} to the domain model.
 * <p>
 * Credentials and HTTP timeouts are deliberately not mapped: they stay in the HTTP adapter.
 * Invalid values are reported as {@link IllegalArgumentException} so that the application fails
 * fast at start-up.
 */
public final class MonitoringPropertiesMapper {

    private MonitoringPropertiesMapper() {
    }

    /**
     * @param properties the bound properties
     * @return the monitored targets, in configuration order
     * @throws IllegalArgumentException when a target is invalid (name, base URL, paths, policy)
     *         or two targets have the same name
     */
    public static MonitoredTargets toDomain(MonitoringProperties properties) {
        List<MonitoredTarget> targets = properties.targets().stream()
                .map(MonitoringPropertiesMapper::toDomain)
                .toList();
        return new MonitoredTargets(targets);
    }

    private static MonitoredTarget toDomain(MonitoringProperties.Target target) {
        try {
            return new MonitoredTarget(target.name(), target.baseUrl(), target.checkPaths(), target.allowedPaths(),
                    new CheckPolicy(target.expectedStatus(), target.maxLatency(), target.expectedBodyContains(),
                            target.expectHealthUp()),
                    target.usersEmails());
        }
        catch (IllegalArgumentException | NullPointerException exception) {
            throw new IllegalArgumentException(
                    "Invalid configuration of monitoring target '" + target.name() + "': " + exception.getMessage(),
                    exception);
        }
    }
}
