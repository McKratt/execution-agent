package ch.poc.remediation.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.StatusQuery;
import ch.poc.remediation.application.port.out.AuditEvent;
import ch.poc.remediation.application.port.out.AuditTrail;
import ch.poc.remediation.application.port.out.FailureReason;
import ch.poc.remediation.application.port.out.RemediationOutcome;
import ch.poc.remediation.application.port.out.RemediationTarget;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationPolicy;
import ch.poc.remediation.domain.Role;
import ch.poc.remediation.domain.ServiceName;
import ch.poc.remediation.domain.ServiceState;
import ch.poc.remediation.domain.ServiceStatus;
import ch.poc.remediation.support.MutableClock;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ServiceStatusLookupServiceTest {

    private static final Caller VIEWER = new Caller("bob", Set.of(Role.VIEWER), "frontend", null);
    private static final Caller NOBODY = new Caller("carol", Set.of(), "frontend", null);
    private static final ServiceName SHOP = new ServiceName("shop-api");

    @Mock
    private RemediationTarget target;

    @Mock
    private AuditTrail auditTrail;

    private final MutableClock clock = MutableClock.startingAt2026();

    private ServiceStatusLookupService service(int maxCalls) {
        return new ServiceStatusLookupService(target, auditTrail,
                new CallAdmission(new RemediationPolicy(10), Set.of(SHOP),
                        new SlidingWindowRateLimiter(maxCalls, Duration.ofMinutes(1), 100, clock)),
                clock);
    }

    @Test
    void should_return_the_status_when_a_viewer_asks_for_an_allowed_service() {
        // Arrange
        given(target.fetchStatus(VIEWER, SHOP))
                .willReturn(new RemediationOutcome.StatusRead(new ServiceStatus(ServiceState.DEGRADED, 3)));

        // Act
        var result = service(20).statusOf(new StatusQuery(VIEWER, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DONE);
        assertThat(result.state()).isEqualTo(ServiceState.DEGRADED);
        assertThat(result.replicas()).isEqualTo(3);
    }

    @Test
    void should_deny_when_the_caller_has_no_role() {
        // Act
        var result = service(20).statusOf(new StatusQuery(NOBODY, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DENIED);
        then(target).shouldHaveNoInteractions();
    }

    @Test
    void should_answer_unknown_service_and_invalid_input_without_calling_the_target() {
        // Arrange
        var service = service(20);

        // Act + Assert
        assertThat(service.statusOf(new StatusQuery(VIEWER, "payroll-api")).outcome())
                .isEqualTo(Outcome.UNKNOWN_SERVICE);
        assertThat(service.statusOf(new StatusQuery(VIEWER, "../x")).outcome()).isEqualTo(Outcome.INVALID_INPUT);
        assertThat(service.statusOf(new StatusQuery(VIEWER, null)).outcome()).isEqualTo(Outcome.INVALID_INPUT);
        then(target).shouldHaveNoInteractions();
    }

    @Test
    void should_answer_upstream_unavailable_when_the_target_fails() {
        // Arrange
        given(target.fetchStatus(VIEWER, SHOP)).willReturn(new RemediationOutcome.Unavailable(FailureReason.TARGET_STATUS, 503));

        // Act
        var result = service(20).statusOf(new StatusQuery(VIEWER, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.UPSTREAM_UNAVAILABLE);
        assertThat(result.state()).isNull();
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        then(auditTrail).should().record(captor.capture());
        assertThat(captor.getValue().failure()).isEqualTo(FailureReason.TARGET_STATUS);
        assertThat(captor.getValue().downstreamStatus()).isEqualTo(503);
    }

    @Test
    void should_answer_rate_limited_when_the_subject_calls_too_often() {
        // Arrange
        given(target.fetchStatus(VIEWER, SHOP))
                .willReturn(new RemediationOutcome.StatusRead(new ServiceStatus(ServiceState.RUNNING, 1)));
        var service = service(1);
        service.statusOf(new StatusQuery(VIEWER, "shop-api"));

        // Act
        var second = service.statusOf(new StatusQuery(VIEWER, "shop-api"));

        // Assert
        assertThat(second.outcome()).isEqualTo(Outcome.RATE_LIMITED);
    }

    @Test
    void should_audit_a_status_read_when_it_succeeds() {
        // Arrange
        given(target.fetchStatus(VIEWER, SHOP))
                .willReturn(new RemediationOutcome.StatusRead(new ServiceStatus(ServiceState.RUNNING, 1)));

        // Act
        service(20).statusOf(new StatusQuery(VIEWER, "shop-api"));

        // Assert
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        then(auditTrail).should().record(captor.capture());
        assertThat(captor.getValue().action()).isEqualTo(ActionKind.STATUS);
        assertThat(captor.getValue().decision()).isEqualTo(Outcome.DONE);
        assertThat(captor.getValue().service()).isEqualTo(SHOP);
    }
}
