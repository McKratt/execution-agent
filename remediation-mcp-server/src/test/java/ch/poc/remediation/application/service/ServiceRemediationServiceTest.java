package ch.poc.remediation.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.RemediationCommand;
import ch.poc.remediation.application.port.in.RemediationResult;
import ch.poc.remediation.application.port.out.AuditEvent;
import ch.poc.remediation.application.port.out.AuditTrail;
import ch.poc.remediation.application.port.out.ExecutionMode;
import ch.poc.remediation.application.port.out.FailureReason;
import ch.poc.remediation.application.port.out.RemediationOutcome;
import ch.poc.remediation.application.port.out.RemediationTarget;
import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import ch.poc.remediation.domain.RemediationPolicy;
import ch.poc.remediation.domain.Role;
import ch.poc.remediation.domain.ServiceName;
import ch.poc.remediation.support.MutableClock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** Branching logic (policy, cooldown, rate limit, dry-run) that is awkward to reach through the ITs. */
@ExtendWith(MockitoExtension.class)
// Lenient: the default answers of the target are set for every test, and each test uses only one of them.
@MockitoSettings(strictness = Strictness.LENIENT)
class ServiceRemediationServiceTest {

    private static final Caller OPERATOR = new Caller("alice", Set.of(Role.OPERATOR), "frontend", "jti-a");
    private static final Caller VIEWER = new Caller("bob", Set.of(Role.VIEWER), "frontend", "jti-b");
    private static final Caller NOBODY = new Caller("carol", Set.of(), "frontend", null);

    @Mock
    private RemediationTarget target;

    @Mock
    private AuditTrail auditTrail;

    private final MutableClock clock = MutableClock.startingAt2026();

    private ServiceRemediationService serviceWith(boolean dryRun, int maxCalls) {
        var admission = new CallAdmission(new RemediationPolicy(10),
                Set.of(new ServiceName("shop-api"), new ServiceName("billing-api")),
                new SlidingWindowRateLimiter(maxCalls, Duration.ofMinutes(1), 100, clock));
        return new ServiceRemediationService(target, auditTrail, admission,
                new CooldownGuard(Duration.ofMinutes(1), 100, clock), dryRun, clock);
    }

    private static RemediationCommand restart(Caller caller, String service) {
        return new RemediationCommand(caller, service, new RemediationAction.Restart());
    }

    private AuditEvent lastAudit() {
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        then(auditTrail).should(atLeastOnce()).record(captor.capture());
        return captor.getValue();
    }

    @BeforeEach
    void target_accepts_by_default() {
        given(target.execute(any(), any(), any(), eq(ExecutionMode.EXECUTE)))
                .willReturn(new RemediationOutcome.Accepted());
        given(target.execute(any(), any(), any(), eq(ExecutionMode.DRY_RUN)))
                .willReturn(new RemediationOutcome.DryRunCompleted());
    }

    @Test
    void should_execute_the_action_when_the_operator_is_allowed_and_dry_run_is_off() {
        // Arrange
        var service = serviceWith(false, 20);

        // Act
        var result = service.remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(result).isEqualTo(RemediationResult.of(Outcome.DONE));
        then(target).should().execute(OPERATOR, new ServiceName("shop-api"), new RemediationAction.Restart(),
                ExecutionMode.EXECUTE);
    }

    @Test
    void should_ask_the_target_for_a_dry_run_when_dry_run_is_on() {
        // Arrange
        var service = serviceWith(true, 20);

        // Act
        var result = service.remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DRY_RUN);
        then(target).should().execute(OPERATOR, new ServiceName("shop-api"), new RemediationAction.Restart(),
                ExecutionMode.DRY_RUN);
        then(target).should(never()).execute(any(), any(), any(), eq(ExecutionMode.EXECUTE));
    }

    @Test
    void should_report_the_requested_replicas_when_a_scale_is_done() {
        // Arrange
        var service = serviceWith(false, 20);

        // Act
        var result = service.remediate(new RemediationCommand(OPERATOR, "shop-api", new RemediationAction.Scale(4)));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DONE);
        assertThat(result.replicas()).isEqualTo(4);
    }

    @Test
    void should_deny_and_never_call_the_target_when_a_viewer_restarts() {
        // Arrange
        var service = serviceWith(false, 20);

        // Act
        var result = service.remediate(restart(VIEWER, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DENIED);
        then(target).shouldHaveNoInteractions();
        assertThat(lastAudit().decision()).isEqualTo(Outcome.DENIED);
    }

    @Test
    void should_deny_when_the_caller_has_no_role() {
        // Act
        var result = serviceWith(false, 20).remediate(restart(NOBODY, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DENIED);
        then(target).shouldHaveNoInteractions();
    }

    @Test
    void should_not_reveal_whether_the_service_exists_when_the_caller_is_denied() {
        // Act: an unknown service asked by a viewer is DENIED, not UNKNOWN_SERVICE
        var result = serviceWith(false, 20).remediate(restart(VIEWER, "nope"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DENIED);
    }

    @Test
    void should_answer_unknown_service_when_the_service_is_not_in_the_allowlist() {
        // Act
        var result = serviceWith(false, 20).remediate(restart(OPERATOR, "payroll-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.UNKNOWN_SERVICE);
        then(target).shouldHaveNoInteractions();
        assertThat(lastAudit().service()).isEqualTo(new ServiceName("payroll-api"));
    }

    @Test
    void should_answer_invalid_input_and_audit_nothing_raw_when_the_name_is_malformed() {
        // Act
        var result = serviceWith(false, 20).remediate(restart(OPERATOR, "SHOP API; rm -rf /"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.INVALID_INPUT);
        then(target).shouldHaveNoInteractions();
        assertThat(lastAudit().service()).isNull();
    }

    @Test
    void should_answer_invalid_input_when_the_service_is_missing() {
        assertThat(serviceWith(false, 20).remediate(restart(OPERATOR, null)).outcome())
                .isEqualTo(Outcome.INVALID_INPUT);
    }

    @Test
    void should_answer_invalid_input_when_the_replicas_are_out_of_range() {
        // Arrange
        var service = serviceWith(false, 50);

        // Act + Assert
        for (int replicas : new int[] {0, -1, 11, Integer.MAX_VALUE}) {
            assertThat(service.remediate(new RemediationCommand(OPERATOR, "shop-api",
                    new RemediationAction.Scale(replicas))).outcome()).isEqualTo(Outcome.INVALID_INPUT);
        }
        then(target).shouldHaveNoInteractions();
    }

    @Test
    void should_answer_cooldown_when_the_same_action_is_repeated_within_the_cooldown() {
        // Arrange
        var service = serviceWith(false, 20);
        service.remediate(restart(OPERATOR, "shop-api"));

        // Act
        var second = service.remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(second.outcome()).isEqualTo(Outcome.COOLDOWN);
        then(target).should().execute(any(), any(), any(), eq(ExecutionMode.EXECUTE));
        then(target).shouldHaveNoMoreInteractions();
    }

    @Test
    void should_execute_again_when_the_cooldown_has_elapsed() {
        // Arrange
        var service = serviceWith(false, 20);
        service.remediate(restart(OPERATOR, "shop-api"));
        clock.advance(Duration.ofMinutes(1));

        // Act
        var again = service.remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(again.outcome()).isEqualTo(Outcome.DONE);
    }

    @Test
    void should_not_apply_the_cooldown_when_another_service_or_action_is_requested() {
        // Arrange
        var service = serviceWith(false, 20);
        service.remediate(restart(OPERATOR, "shop-api"));

        // Act + Assert
        assertThat(service.remediate(restart(OPERATOR, "billing-api")).outcome()).isEqualTo(Outcome.DONE);
        assertThat(service.remediate(new RemediationCommand(OPERATOR, "shop-api",
                new RemediationAction.ClearCache())).outcome()).isEqualTo(Outcome.DONE);
    }

    @Test
    void should_apply_the_rate_limit_per_subject_when_two_subjects_call() {
        // Arrange
        var service = serviceWith(false, 2);
        service.remediate(restart(VIEWER, "shop-api"));
        service.remediate(restart(VIEWER, "shop-api"));

        // Act
        var third = service.remediate(restart(OPERATOR, "shop-api"));
        var otherSubject = service.remediate(restart(new Caller("dave", Set.of(Role.OPERATOR), null, null),
                "shop-api"));

        // Assert: the refused (DENIED) calls of bob did not touch alice, and alice's first call is fine
        assertThat(third.outcome()).isEqualTo(Outcome.DONE);
        assertThat(otherSubject.outcome()).isEqualTo(Outcome.DONE);
    }

    @Test
    void should_count_the_denied_calls_in_the_rate_limit() {
        // Arrange
        var service = serviceWith(false, 2);
        service.remediate(restart(VIEWER, "shop-api"));
        service.remediate(restart(VIEWER, "shop-api"));

        // Act
        var third = service.remediate(restart(VIEWER, "shop-api"));

        // Assert
        assertThat(third.outcome()).isEqualTo(Outcome.RATE_LIMITED);
        then(target).shouldHaveNoInteractions();
    }

    @Test
    void should_answer_upstream_unavailable_when_the_target_cannot_be_reached() {
        // Arrange
        given(target.execute(any(), any(), any(), any())).willReturn(new RemediationOutcome.Unavailable(FailureReason.TARGET_IO));

        // Act
        var result = serviceWith(false, 20).remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.UPSTREAM_UNAVAILABLE);
    }

    @Test
    void should_audit_the_reason_and_the_http_status_but_answer_closed_when_the_target_is_unavailable() {
        // Arrange
        given(target.execute(any(), any(), any(), any()))
                .willReturn(new RemediationOutcome.Unavailable(FailureReason.TOKEN_EXCHANGE_REFUSED, 403));

        // Act
        var result = serviceWith(false, 20).remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(result).isEqualTo(RemediationResult.of(Outcome.UPSTREAM_UNAVAILABLE));
        var event = lastAudit();
        assertThat(event.failure()).isEqualTo(FailureReason.TOKEN_EXCHANGE_REFUSED);
        assertThat(event.downstreamStatus()).isEqualTo(403);
        assertThat(event.downstream()).isEqualTo(AuditEvent.Downstream.UNAVAILABLE);
    }

    @Test
    void should_audit_no_failure_when_the_action_is_done() {
        // Act
        serviceWith(false, 20).remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(lastAudit().failure()).isNull();
        assertThat(lastAudit().downstreamStatus()).isNull();
    }

    @Test
    void should_answer_upstream_unavailable_when_the_token_exchange_fails_in_dry_run() {
        // Arrange: in dry-run the target still exchanges the token; a failure must not look like a success
        given(target.execute(any(), any(), any(), eq(ExecutionMode.DRY_RUN)))
                .willReturn(new RemediationOutcome.Unavailable(FailureReason.TARGET_IO));

        // Act
        var result = serviceWith(true, 20).remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.UPSTREAM_UNAVAILABLE);
    }

    @Test
    void should_audit_who_what_and_decision_when_an_action_is_done() {
        // Act
        serviceWith(false, 20).remediate(new RemediationCommand(OPERATOR, "shop-api",
                new RemediationAction.Scale(3)));

        // Assert
        var event = lastAudit();
        assertThat(event.caller()).isEqualTo(OPERATOR);
        assertThat(event.action()).isEqualTo(ActionKind.SCALE);
        assertThat(event.service()).isEqualTo(new ServiceName("shop-api"));
        assertThat(event.replicas()).isEqualTo(3);
        assertThat(event.decision()).isEqualTo(Outcome.DONE);
        assertThat(event.at()).isEqualTo(clock.instant());
    }

    @Test
    void should_audit_one_event_per_call_whatever_the_decision() {
        // Arrange
        var service = serviceWith(false, 20);

        // Act
        service.remediate(restart(OPERATOR, "shop-api"));
        service.remediate(restart(OPERATOR, "shop-api"));
        service.remediate(restart(VIEWER, "shop-api"));
        service.remediate(restart(OPERATOR, "payroll-api"));
        service.remediate(restart(OPERATOR, "BAD NAME"));

        // Assert
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        then(auditTrail).should(times(5)).record(captor.capture());
        assertThat(captor.getAllValues()).extracting(AuditEvent::decision).containsExactly(Outcome.DONE,
                Outcome.COOLDOWN, Outcome.DENIED, Outcome.UNKNOWN_SERVICE, Outcome.INVALID_INPUT);
    }

    @Test
    void should_still_answer_when_the_audit_trail_misbehaves() {
        // Arrange: the port contract says "never throws"; the service must not rely on it for the decision
        willThrow(new IllegalStateException("audit down")).given(auditTrail).record(any());

        // Act
        var result = serviceWith(false, 20).remediate(restart(OPERATOR, "shop-api"));

        // Assert
        assertThat(result.outcome()).isEqualTo(Outcome.DONE);
    }

    @Test
    void should_list_the_audit_decisions_as_a_closed_set() {
        assertThat(List.of(Outcome.values())).extracting(Enum::name).containsExactlyInAnyOrder("DONE", "DRY_RUN",
                "DENIED", "UNKNOWN_SERVICE", "INVALID_INPUT", "COOLDOWN", "RATE_LIMITED", "UPSTREAM_UNAVAILABLE");
    }
}
