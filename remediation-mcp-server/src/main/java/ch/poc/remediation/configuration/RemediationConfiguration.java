package ch.poc.remediation.configuration;

import ch.poc.remediation.application.port.in.ServiceRemediation;
import ch.poc.remediation.application.port.in.ServiceStatusLookup;
import ch.poc.remediation.application.port.out.AuditTrail;
import ch.poc.remediation.application.port.out.RemediationTarget;
import ch.poc.remediation.application.service.CallAdmission;
import ch.poc.remediation.application.service.CooldownGuard;
import ch.poc.remediation.application.service.ServiceRemediationService;
import ch.poc.remediation.application.service.ServiceStatusLookupService;
import ch.poc.remediation.application.service.SlidingWindowRateLimiter;
import ch.poc.remediation.domain.RemediationPolicy;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the application services (they carry no stereotype). The adapters are created in their own packages.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RemediationProperties.class)
class RemediationConfiguration {

    /** Upper bound on the entries kept by the rate limiter and the cooldown: memory stays bounded. */
    private static final int MAX_TRACKED = 10_000;

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    CallAdmission callAdmission(RemediationProperties properties, Clock clock) {
        var rateLimit = properties.rateLimit();
        return new CallAdmission(new RemediationPolicy(properties.maxReplicas()), properties.allowedServices(),
                new SlidingWindowRateLimiter(rateLimit.maxCalls(), rateLimit.window(), MAX_TRACKED, clock));
    }

    @Bean
    ServiceStatusLookup serviceStatusLookup(RemediationTarget target, AuditTrail auditTrail, CallAdmission admission,
            Clock clock) {
        return new ServiceStatusLookupService(target, auditTrail, admission, clock);
    }

    @Bean
    ServiceRemediation serviceRemediation(RemediationTarget target, AuditTrail auditTrail, CallAdmission admission,
            RemediationProperties properties, Clock clock) {
        return new ServiceRemediationService(target, auditTrail, admission,
                new CooldownGuard(properties.cooldown(), MAX_TRACKED, clock), properties.dryRun(), clock);
    }
}
