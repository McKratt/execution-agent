package ch.poc.agentmonitoring.adapter.in.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;
import ch.poc.agentmonitoring.config.MonitoringProperties;

/**
 * Creates the {@link MonitoringScheduler} unless {@code monitoring.scheduler.enabled} is
 * {@code false} (integration tests call {@link MonitoringCycle#run()} directly). Scheduling
 * itself is enabled by {@code @EnableScheduling} on the application class.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "monitoring.scheduler.enabled", matchIfMissing = true)
public class SchedulerConfiguration {

    private static final Logger LOGGER = LoggerFactory.getLogger(SchedulerConfiguration.class);

    @Bean
    MonitoringScheduler monitoringScheduler(MonitoringCycle monitoringCycle, MonitoringProperties properties) {
        LOGGER.info("Monitoring scheduler enabled: poll interval {} (between the end of a cycle and the next one), "
                + "initial delay {}", properties.pollInterval(), properties.initialDelay());
        return new MonitoringScheduler(monitoringCycle);
    }
}
