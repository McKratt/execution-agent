package ch.poc.remediation.configuration;

import ch.poc.remediation.domain.ServiceName;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the use cases. {@code dryRun} is a deployment property and never a parameter of a tool: the model
 * cannot switch it off. The {@code remediation.idp.*} and {@code remediation.target.*} keys are bound by the
 * adapters that need them.
 *
 * @param dryRun      when true (default) every step runs but the call that changes the target service
 * @param services    allowlist of the services that can be managed
 * @param maxReplicas upper bound of {@code scale_service}
 * @param cooldown    minimum delay between two identical changes of the same user
 * @param rateLimit   maximum calls per user in a sliding window
 */
@ConfigurationProperties("remediation")
record RemediationProperties(@DefaultValue("true") boolean dryRun, List<String> services,
        @DefaultValue("10") int maxReplicas, @DefaultValue("1m") Duration cooldown, @DefaultValue RateLimit rateLimit) {

    record RateLimit(@DefaultValue("20") int maxCalls, @DefaultValue("1m") Duration window) {
    }

    RemediationProperties {
        if (services == null || services.isEmpty()) {
            throw new IllegalArgumentException("remediation.services must list at least one service (REMEDIATION_SERVICES)");
        }
        for (int i = 0; i < services.size(); i++) {
            if (ServiceName.parse(services.get(i)).isEmpty()) {
                throw new IllegalArgumentException("remediation.services[" + i + "] is not a valid service name");
            }
        }
        if (maxReplicas < 1) {
            throw new IllegalArgumentException("remediation.max-replicas must be at least 1");
        }
        if (cooldown == null || cooldown.isNegative()) {
            throw new IllegalArgumentException("remediation.cooldown must not be negative");
        }
        if (rateLimit.maxCalls() < 1 || rateLimit.window() == null || rateLimit.window().isZero()
                || rateLimit.window().isNegative()) {
            throw new IllegalArgumentException("remediation.rate-limit must be positive");
        }
    }

    Set<ServiceName> allowedServices() {
        return services.stream().map(ServiceName::new).collect(Collectors.toUnmodifiableSet());
    }
}
