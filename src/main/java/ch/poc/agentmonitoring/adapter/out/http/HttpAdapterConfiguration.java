package ch.poc.agentmonitoring.adapter.out.http;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.port.out.TargetHttpClient;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;
import ch.poc.agentmonitoring.config.MonitoringProperties;

/**
 * Creates the outgoing HTTP adapter beans: the per-target {@link RestClient}s (built from the
 * auto-configured, prototype-scoped {@link RestClient.Builder}), the deterministic
 * {@link TargetProbe} and the {@link TargetHttpClient} used by the AI fetch tool.
 */
@Configuration(proxyBeanMethods = false)
public class HttpAdapterConfiguration {

    @Bean
    TargetRestClients targetRestClients(RestClient.Builder restClientBuilder, MonitoringProperties properties) {
        return new TargetRestClients(restClientBuilder, properties);
    }

    @Bean
    TargetProbe targetProbe(TargetRestClients clients, MonitoringProperties properties, Clock clock) {
        return new RestClientTargetProbe(clients, properties.http().maxResponseBytes(), clock);
    }

    @Bean
    TargetHttpClient targetHttpClient(TargetRestClients clients, MonitoredTargets monitoredTargets,
            MonitoringProperties properties) {
        return new RestClientTargetHttpClient(clients, monitoredTargets, properties.http().maxResponseBytes());
    }
}
