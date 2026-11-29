package ch.poc.agentmonitoring.application.port.in;

/**
 * Runs one monitoring cycle over every configured target: deterministic probes, anomaly
 * detection, de-duplication, and AI investigation of new anomalies only.
 * <p>
 * Implementations must never throw: a failure on one target must not prevent the other targets
 * from being checked, nor kill the scheduler thread.
 */
public interface MonitoringCycle {

    void run();
}
