package ch.poc.remediation.adapter.out.audit;

import ch.poc.remediation.application.port.out.AuditTrail;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RemediationAuditAdapterConfiguration {

    @Bean
    AuditTrail auditTrail() {
        return new LoggingAuditTrail();
    }
}
