package ch.poc.agentmonitoring.application.domain.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import ch.poc.agentmonitoring.application.domain.model.Anomaly;
import ch.poc.agentmonitoring.application.domain.model.CheckPolicy;
import ch.poc.agentmonitoring.application.domain.model.IncidentReport;
import ch.poc.agentmonitoring.application.domain.model.InvestigationStatus;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;
import ch.poc.agentmonitoring.application.domain.model.Severity;
import ch.poc.agentmonitoring.application.port.out.IncidentInvestigator;
import ch.poc.agentmonitoring.application.port.out.IncidentReportPublisher;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;

/**
 * Unit tests of {@link MonitoringCycleService} with hand-written fakes for every port and a
 * mutable clock: investigation only on anomalies, de-duplication and cooldown, recovery, and
 * isolation of failing targets.
 */
class MonitoringCycleServiceTest {

    private static final Duration COOLDOWN = Duration.ofMinutes(30);

    private static final int MAX_INVESTIGATIONS_PER_HOUR = 20;

    private static final String HEALTH = "/actuator/health";

    private static final String UP = "{\"status\":\"UP\"}";

    private static final String DOWN = "{\"status\":\"DOWN\"}";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T10:00:00Z"));

    private final FakeProbe probe = new FakeProbe();

    private final RecordingInvestigator investigator = new RecordingInvestigator();

    private final RecordingPublisher publisher = new RecordingPublisher();

    private final MonitoredTarget shop = target("shop");

    private final MonitoredTarget billing = target("billing");

    private final MonitoringCycleService cycle = cycle(MAX_INVESTIGATIONS_PER_HOUR);

    @Test
    void should_not_call_investigator_when_all_checks_pass() {
        probe.respond("shop", 200, UP);
        probe.respond("billing", 200, UP);

        cycle.run();

        assertThat(investigator.investigated).isEmpty();
        assertThat(publisher.published).isEmpty();
        assertThat(probe.calls).containsExactly("shop" + HEALTH, "billing" + HEALTH);
    }

    @Test
    void should_call_investigator_once_when_anomaly_is_detected() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 200, UP);

        cycle.run();

        assertThat(investigator.investigated).hasSize(1);
        assertThat(investigator.investigated.get(0).targetName()).isEqualTo("shop");
        assertThat(publisher.published).hasSize(1);
        assertThat(publisher.published.get(0).status()).isEqualTo(InvestigationStatus.COMPLETED);
        assertThat(publisher.published.get(0).targetName()).isEqualTo("shop");
    }

    @Test
    void should_not_call_investigator_again_when_same_anomaly_within_cooldown() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 200, UP);

        cycle.run();
        clock.advance(COOLDOWN.minusSeconds(1));
        cycle.run();

        assertThat(investigator.investigated).hasSize(1);
        assertThat(publisher.published).hasSize(1);
    }

    @Test
    void should_call_investigator_again_when_cooldown_has_expired() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 200, UP);

        cycle.run();
        clock.advance(COOLDOWN);
        cycle.run();

        assertThat(investigator.investigated).hasSize(2);
        assertThat(publisher.published).hasSize(2);
    }

    @Test
    void should_call_investigator_when_anomaly_fingerprint_changes() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 200, UP);
        cycle.run();

        probe.respond("shop", 200, DOWN);
        clock.advance(Duration.ofMinutes(1));
        cycle.run();

        assertThat(investigator.investigated).hasSize(2);
        assertThat(investigator.investigated.get(1).fingerprint()).isEqualTo("HEALTH_NOT_UP@/actuator/health");
    }

    @Test
    void should_investigate_again_when_target_recovered_then_failed() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 200, UP);
        cycle.run();

        probe.respond("shop", 200, UP);
        clock.advance(Duration.ofMinutes(1));
        cycle.run();

        probe.respond("shop", 503, DOWN);
        clock.advance(Duration.ofMinutes(1));
        cycle.run();

        assertThat(investigator.investigated).hasSize(2);
        assertThat(publisher.published).hasSize(2);
    }

    @Test
    void should_continue_with_next_target_when_one_target_fails() {
        probe.fail("shop");
        probe.respond("billing", 503, DOWN);

        cycle.run();

        assertThat(investigator.investigated).hasSize(1);
        assertThat(investigator.investigated.get(0).targetName()).isEqualTo("billing");
        assertThat(publisher.published).hasSize(1);
    }

    @Test
    void should_publish_failed_report_when_investigator_throws() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 200, UP);
        investigator.failing = true;

        cycle.run();

        assertThat(publisher.published).hasSize(1);
        assertThat(publisher.published.get(0).status()).isEqualTo(InvestigationStatus.FAILED);
        assertThat(publisher.published.get(0).probableCause()).isEqualTo("investigator error");
    }

    @Test
    void should_continue_when_publisher_throws() {
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 503, DOWN);
        publisher.failing = true;

        cycle.run();

        assertThat(investigator.investigated).hasSize(2);
    }

    @Test
    void should_publish_not_investigated_report_when_hourly_investigation_limit_is_reached() {
        MonitoringCycleService limited = cycle(1);
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 503, DOWN);

        limited.run();

        assertThat(investigator.investigated).hasSize(1);
        assertThat(investigator.investigated.get(0).targetName()).isEqualTo("shop");
        assertThat(publisher.published).hasSize(2);
        IncidentReport skipped = publisher.published.get(1);
        assertThat(skipped.targetName()).isEqualTo("billing");
        assertThat(skipped.status()).isEqualTo(InvestigationStatus.NOT_INVESTIGATED);
        assertThat(skipped.probableCause()).contains("limit of 1 investigations per hour");
        assertThat(skipped.usersNotified()).isFalse();
    }

    @Test
    void should_publish_not_investigated_report_only_once_when_limit_is_still_reached() {
        MonitoringCycleService limited = cycle(1);
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 503, DOWN);

        limited.run();
        clock.advance(Duration.ofMinutes(5));
        limited.run();

        assertThat(investigator.investigated).hasSize(1);
        assertThat(publisher.published).hasSize(2);
    }

    @Test
    void should_investigate_skipped_anomaly_when_rolling_hour_has_passed() {
        MonitoringCycleService limited = cycle(1);
        probe.respond("shop", 503, DOWN);
        probe.respond("billing", 503, DOWN);
        limited.run();

        probe.respond("shop", 200, UP);
        clock.advance(Duration.ofMinutes(59));
        limited.run();
        assertThat(investigator.investigated).hasSize(1);

        clock.advance(Duration.ofMinutes(1));
        limited.run();

        assertThat(investigator.investigated).extracting(Anomaly::targetName).containsExactly("shop", "billing");
        assertThat(publisher.published).hasSize(3);
        assertThat(publisher.published.get(2).targetName()).isEqualTo("billing");
        assertThat(publisher.published.get(2).status()).isEqualTo(InvestigationStatus.COMPLETED);
    }

    @Test
    void should_reject_configuration_when_hourly_investigation_limit_is_not_positive() {
        assertThatThrownBy(() -> cycle(0)).isInstanceOf(IllegalArgumentException.class);
    }

    private MonitoringCycleService cycle(int maxInvestigationsPerHour) {
        return new MonitoringCycleService(new MonitoredTargets(List.of(shop, billing)), probe, new AnomalyDetector(),
                investigator, publisher, COOLDOWN, maxInvestigationsPerHour, clock);
    }

    private static MonitoredTarget target(String name) {
        return new MonitoredTarget(name, URI.create("https://" + name + ".example.com"), List.of(HEALTH), List.of(),
                new CheckPolicy(200, Duration.ofSeconds(2), null, true), List.of("users@example.com"));
    }

    /** Probe returning scripted responses per target, or throwing for a failing target. */
    private final class FakeProbe implements TargetProbe {

        private final Map<String, ProbeResult> responses = new HashMap<>();

        private final List<String> failing = new ArrayList<>();

        private final List<String> calls = new ArrayList<>();

        void respond(String targetName, int status, String body) {
            failing.remove(targetName);
            responses.put(targetName,
                    new ProbeResult(targetName, HEALTH, clock.instant(), status, Duration.ofMillis(50), body, null));
        }

        void fail(String targetName) {
            failing.add(targetName);
        }

        @Override
        public ProbeResult probe(MonitoredTarget target, String checkPath) {
            calls.add(target.name() + checkPath);
            if (failing.contains(target.name())) {
                throw new IllegalStateException("simulated probe defect");
            }
            return responses.get(target.name());
        }
    }

    /** Investigator recording the anomalies it receives. */
    private static final class RecordingInvestigator implements IncidentInvestigator {

        private final List<Anomaly> investigated = new ArrayList<>();

        private boolean failing;

        @Override
        public IncidentReport investigate(MonitoredTarget target, Anomaly anomaly) {
            investigated.add(anomaly);
            if (failing) {
                throw new IllegalStateException("simulated investigator defect");
            }
            return new IncidentReport(target.name(), anomaly.detectedAt(), InvestigationStatus.COMPLETED, "summary",
                    "cause", List.of("evidence"), "fix", Severity.HIGH, 0.8, false, anomaly);
        }
    }

    /** Publisher recording the reports it receives. */
    private static final class RecordingPublisher implements IncidentReportPublisher {

        private final List<IncidentReport> published = new ArrayList<>();

        private boolean failing;

        @Override
        public void publish(IncidentReport report) {
            published.add(report);
            if (failing) {
                throw new IllegalStateException("simulated publisher defect");
            }
        }
    }

    /** Clock that only moves when told to. */
    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
