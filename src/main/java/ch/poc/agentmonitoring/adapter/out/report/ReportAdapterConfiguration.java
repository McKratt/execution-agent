package ch.poc.agentmonitoring.adapter.out.report;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;

/**
 * Creates the {@link IncidentReportPublisher} (structured log + Micrometer counter).
 */
@Configuration(proxyBeanMethods = false)
public class ReportAdapterConfiguration {

    @Bean
    IncidentReportPublisher incidentReportPublisher(MeterRegistry meterRegistry) {
        return new LoggingIncidentReportPublisher(meterRegistry);
    }
}
