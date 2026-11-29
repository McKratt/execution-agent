package ch.poc.agentmonitoring.application.domain.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.InvestigationStatus;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;
import ch.poc.agentmonitoring.application.port.in.MonitoringCycle;
import ch.poc.agentmonitoring.application.port.out.IncidentInvestigator;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;

/**
 * Runs one monitoring cycle: probes every check path of every target, detects anomalies
 * deterministically, de-duplicates them per target, sends only new anomalies to the
 * {@link IncidentInvestigator} (the only place where the LLM can be invoked) and publishes the
 * resulting {@link IncidentReport}.
 * <p>
 * De-duplication state is kept in memory: an anomaly with the same fingerprint as the last
 * investigated one is not investigated again before the investigation cooldown has expired.
 * A target whose checks pass again is considered recovered and its state is cleared.
 * <p>
 * Cost guard: at most {@code maxInvestigationsPerHour} investigations are started in any rolling
 * hour, over all targets (a flapping target, or many failing targets, cannot multiply LLM calls).
 * Above the cap the anomaly is published once as a {@link InvestigationStatus#NOT_INVESTIGATED}
 * report built from the deterministic findings, and investigated in a later cycle when the window
 * has room again (if it is still present).
 * <p>
 * {@link #run()} never throws: a failure on one target is logged and the next target is checked.
 */
public final class MonitoringCycleService implements MonitoringCycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(MonitoringCycleService.class);

    private final MonitoredTargets targets;

    private final TargetProbe probe;

    private final AnomalyDetector detector;

    private final IncidentInvestigator investigator;

    private final IncidentReportPublisher publisher;

    private static final Duration RATE_WINDOW = Duration.ofHours(1);

    private final Duration investigationCooldown;

    private final int maxInvestigationsPerHour;

    private final Clock clock;

    private final Map<String, ActiveIncident> activeIncidents = new ConcurrentHashMap<>();

    /** Start times of the investigations of the last rolling hour, oldest first. */
    private final Deque<Instant> recentInvestigations = new ArrayDeque<>();

    /**
     * @param maxInvestigationsPerHour maximum number of investigations (LLM calls) started in any
     *        rolling hour, over all targets; strictly positive
     */
    public MonitoringCycleService(MonitoredTargets targets, TargetProbe probe, AnomalyDetector detector,
            IncidentInvestigator investigator, IncidentReportPublisher publisher, Duration investigationCooldown,
            int maxInvestigationsPerHour, Clock clock) {
        this.targets = Objects.requireNonNull(targets, "targets");
        this.probe = Objects.requireNonNull(probe, "probe");
        this.detector = Objects.requireNonNull(detector, "detector");
        this.investigator = Objects.requireNonNull(investigator, "investigator");
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.investigationCooldown = Objects.requireNonNull(investigationCooldown, "investigationCooldown");
        if (maxInvestigationsPerHour <= 0) {
            throw new IllegalArgumentException("maxInvestigationsPerHour must be positive");
        }
        this.maxInvestigationsPerHour = maxInvestigationsPerHour;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void run() {
        long start = System.nanoTime();
        int anomalies = 0;
        int failures = 0;
        for (MonitoredTarget target : targets.all()) {
            try {
                if (check(target)) {
                    anomalies++;
                }
            }
            catch (RuntimeException exception) {
                failures++;
                LOGGER.warn("Monitoring of target {} failed: {}", target.name(), exception.getClass().getSimpleName());
            }
        }
        LOGGER.info("Monitoring cycle finished: targets={} anomalies={} failures={} durationMs={}",
                targets.all().size(), anomalies, failures, Duration.ofNanos(System.nanoTime() - start).toMillis());
    }

    /**
     * @return whether an anomaly was detected on the target
     */
    private boolean check(MonitoredTarget target) {
        List<ProbeResult> results = new ArrayList<>(target.checkPaths().size());
        for (String path : target.checkPaths()) {
            results.add(probe.probe(target, path));
        }
        Instant now = clock.instant();
        Optional<Anomaly> detected = detector.detect(target, results, now);
        if (detected.isEmpty()) {
            if (activeIncidents.remove(target.name()) != null) {
                LOGGER.info("Target {} recovered", target.name());
            }
            else {
                LOGGER.debug("Target {} is healthy", target.name());
            }
            return false;
        }
        Anomaly anomaly = detected.get();
        String fingerprint = anomaly.fingerprint();
        ActiveIncident active = activeIncidents.get(target.name());
        boolean sameAnomaly = active != null && active.fingerprint().equals(fingerprint);
        if (sameAnomaly && active.investigated()
                && now.isBefore(active.reportedAt().plus(investigationCooldown))) {
            LOGGER.debug("Target {}: anomaly {} already investigated at {}, still in cooldown", target.name(),
                    fingerprint, active.reportedAt());
            return true;
        }
        if (!tryAcquireInvestigation(now)) {
            if (sameAnomaly && !active.investigated()) {
                LOGGER.debug("Target {}: anomaly {} still waiting for the investigation rate limit", target.name(),
                        fingerprint);
                return true;
            }
            LOGGER.warn("Target {}: anomaly detected ({} finding(s)) but not investigated: limit of {} "
                    + "investigations per hour reached", target.name(), anomaly.findings().size(),
                    maxInvestigationsPerHour);
            publish(IncidentReport.withoutAiAnalysis(anomaly, InvestigationStatus.NOT_INVESTIGATED,
                    "AI investigation skipped: limit of " + maxInvestigationsPerHour
                            + " investigations per hour reached",
                    now));
            activeIncidents.put(target.name(), new ActiveIncident(fingerprint, now, false));
            return true;
        }
        LOGGER.info("Target {}: anomaly detected ({} finding(s)), starting investigation", target.name(),
                anomaly.findings().size());
        IncidentReport report = investigate(target, anomaly, now);
        publish(report);
        activeIncidents.put(target.name(), new ActiveIncident(fingerprint, now, true));
        return true;
    }

    /**
     * Reserves one investigation in the rolling one-hour window.
     *
     * @return {@code false} when {@code maxInvestigationsPerHour} investigations were already
     *         started within the last hour
     */
    private synchronized boolean tryAcquireInvestigation(Instant now) {
        Instant windowStart = now.minus(RATE_WINDOW);
        while (!recentInvestigations.isEmpty() && !recentInvestigations.peekFirst().isAfter(windowStart)) {
            recentInvestigations.pollFirst();
        }
        if (recentInvestigations.size() >= maxInvestigationsPerHour) {
            return false;
        }
        recentInvestigations.addLast(now);
        return true;
    }

    private IncidentReport investigate(MonitoredTarget target, Anomaly anomaly, Instant now) {
        try {
            IncidentReport report = investigator.investigate(target, anomaly);
            if (report == null) {
                LOGGER.warn("Investigator returned no report for target {}", target.name());
                return IncidentReport.withoutAiAnalysis(anomaly, InvestigationStatus.FAILED, "investigator error",
                        now);
            }
            return report;
        }
        catch (RuntimeException exception) {
            LOGGER.warn("Investigator failed for target {}: {}", target.name(), exception.getClass().getSimpleName());
            return IncidentReport.withoutAiAnalysis(anomaly, InvestigationStatus.FAILED, "investigator error", now);
        }
    }

    private void publish(IncidentReport report) {
        try {
            publisher.publish(report);
        }
        catch (RuntimeException exception) {
            LOGGER.warn("Publishing the incident report of target {} failed: {}", report.targetName(),
                    exception.getClass().getSimpleName());
        }
    }

    /**
     * Last reported anomaly of a target.
     *
     * @param fingerprint fingerprint of the anomaly
     * @param reportedAt when it was sent to the investigator, or reported without investigation
     * @param investigated {@code false} when it was skipped because of the investigation rate limit
     */
    private record ActiveIncident(String fingerprint, Instant reportedAt, boolean investigated) {
    }
}
