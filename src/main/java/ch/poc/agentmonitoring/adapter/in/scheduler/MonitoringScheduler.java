package ch.poc.agentmonitoring.adapter.in.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;

/**
 * Driving adapter that triggers a {@link MonitoringCycle} periodically.
 * <p>
 * {@code fixedDelay} measures the delay from the end of a cycle to the start of the next one, so
 * two cycles never overlap. Both values accept ISO-8601 ({@code PT30S}, {@code PT5M}) or simple
 * ({@code 30s}, {@code 5m}) durations.
 */
class MonitoringScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(MonitoringScheduler.class);

    private final MonitoringCycle monitoringCycle;

    MonitoringScheduler(MonitoringCycle monitoringCycle) {
        this.monitoringCycle = monitoringCycle;
    }

    // Defaults identical to the MonitoringProperties defaults, used only if the keys are absent.
    @Scheduled(fixedDelayString = "${monitoring.poll-interval:PT5M}",
            initialDelayString = "${monitoring.initial-delay:PT30S}")
    public void triggerCycle() {
        try {
            monitoringCycle.run();
        }
        catch (RuntimeException exception) {
            // MonitoringCycle must not throw; never let an exception kill the scheduled task.
            // Only the exception class is logged: messages may carry data fetched from targets.
            LOGGER.error("Monitoring cycle failed: {}", exception.getClass().getSimpleName());
        }
    }
}
