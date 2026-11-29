package ch.poc.agentmonitoring.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.domain.service.AnomalyDetector;
import ch.poc.agentmonitoring.application.domain.service.MonitoringCycleService;
import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;
import ch.poc.agentmonitoring.application.port.out.IncidentInvestigator;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;

/**
 * Creates the domain beans (the domain itself has no Spring annotation): the monitored targets
 * mapped from the configuration, the single {@link Clock}, the anomaly detector and the
 * monitoring cycle.
 */
@Configuration(proxyBeanMethods = false)
public class DomainConfiguration {

    @Bean
    MonitoredTargets monitoredTargets(MonitoringProperties properties) {
        return MonitoringPropertiesMapper.toDomain(properties);
    }

    @Bean
    Clock monitoringClock() {
        return Clock.systemUTC();
    }

    @Bean
    AnomalyDetector anomalyDetector() {
        return new AnomalyDetector();
    }

    @Bean
    MonitoringCycle monitoringCycle(MonitoredTargets monitoredTargets, TargetProbe targetProbe,
            AnomalyDetector anomalyDetector, IncidentInvestigator incidentInvestigator,
            IncidentReportPublisher incidentReportPublisher, MonitoringProperties properties, Clock clock) {
        return new MonitoringCycleService(monitoredTargets, targetProbe, anomalyDetector, incidentInvestigator,
                incidentReportPublisher, properties.investigationCooldown(), properties.maxInvestigationsPerHour(),
                clock);
    }
}
