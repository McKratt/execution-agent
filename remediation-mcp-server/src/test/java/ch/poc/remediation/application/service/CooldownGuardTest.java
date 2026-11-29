package ch.poc.remediation.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.domain.ActionKind;
import ch.poc.remediation.domain.ServiceName;
import ch.poc.remediation.support.MutableClock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class CooldownGuardTest {

    private final MutableClock clock = MutableClock.startingAt2026();
    private final ServiceName shop = new ServiceName("shop-api");
    private final ServiceName billing = new ServiceName("billing-api");

    @Test
    void should_refuse_the_same_action_when_it_is_repeated_within_the_cooldown() {
        // Arrange
        var guard = new CooldownGuard(Duration.ofMinutes(1), 100, clock);
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isTrue();

        // Act
        clock.advance(Duration.ofSeconds(59));

        // Assert
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isFalse();
    }

    @Test
    void should_accept_the_same_action_when_the_cooldown_has_elapsed() {
        // Arrange
        var guard = new CooldownGuard(Duration.ofMinutes(1), 100, clock);
        guard.tryAcquire("alice", ActionKind.RESTART, shop);

        // Act
        clock.advance(Duration.ofSeconds(60));

        // Assert
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isTrue();
    }

    @Test
    void should_not_restart_the_cooldown_when_a_call_is_refused() {
        // Arrange
        var guard = new CooldownGuard(Duration.ofMinutes(1), 100, clock);
        guard.tryAcquire("alice", ActionKind.RESTART, shop);
        clock.advance(Duration.ofSeconds(40));
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isFalse();

        // Act: 61 s after the accepted call
        clock.advance(Duration.ofSeconds(21));

        // Assert
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isTrue();
    }

    @Test
    void should_scope_the_cooldown_to_subject_action_and_service() {
        // Arrange
        var guard = new CooldownGuard(Duration.ofMinutes(1), 100, clock);
        guard.tryAcquire("alice", ActionKind.RESTART, shop);

        // Act + Assert
        assertThat(guard.tryAcquire("bob", ActionKind.RESTART, shop)).isTrue();
        assertThat(guard.tryAcquire("alice", ActionKind.SCALE, shop)).isTrue();
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, billing)).isTrue();
    }

    @Test
    void should_bound_the_number_of_tracked_keys_when_many_keys_are_used() {
        // Arrange
        var guard = new CooldownGuard(Duration.ofMinutes(1), 2, clock);
        guard.tryAcquire("a", ActionKind.RESTART, shop);
        guard.tryAcquire("b", ActionKind.RESTART, shop);

        // Act
        guard.tryAcquire("c", ActionKind.RESTART, shop);

        // Assert
        assertThat(guard.trackedKeys()).isEqualTo(2);
    }

    @Test
    void should_accept_everything_when_the_cooldown_is_zero() {
        // Arrange
        var guard = new CooldownGuard(Duration.ZERO, 100, clock);

        // Act + Assert
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isTrue();
        assertThat(guard.tryAcquire("alice", ActionKind.RESTART, shop)).isTrue();
    }
}
