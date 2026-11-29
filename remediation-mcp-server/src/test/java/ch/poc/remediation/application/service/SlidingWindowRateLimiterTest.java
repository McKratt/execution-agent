package ch.poc.remediation.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.poc.remediation.support.MutableClock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {

    private final MutableClock clock = MutableClock.startingAt2026();

    @Test
    void should_accept_the_calls_up_to_the_maximum_when_they_fall_in_the_same_window() {
        // Arrange
        var limiter = new SlidingWindowRateLimiter(3, Duration.ofMinutes(1), 100, clock);

        // Act + Assert
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isFalse();
    }

    @Test
    void should_keep_the_limit_per_subject_when_two_subjects_call() {
        // Arrange
        var limiter = new SlidingWindowRateLimiter(1, Duration.ofMinutes(1), 100, clock);
        limiter.tryAcquire("alice");

        // Act + Assert
        assertThat(limiter.tryAcquire("alice")).isFalse();
        assertThat(limiter.tryAcquire("bob")).isTrue();
    }

    @Test
    void should_accept_again_when_the_window_has_slid_past_the_old_calls() {
        // Arrange
        var limiter = new SlidingWindowRateLimiter(2, Duration.ofMinutes(1), 100, clock);
        limiter.tryAcquire("alice");
        limiter.tryAcquire("alice");
        assertThat(limiter.tryAcquire("alice")).isFalse();

        // Act
        clock.advance(Duration.ofSeconds(61));

        // Assert
        assertThat(limiter.tryAcquire("alice")).isTrue();
    }

    @Test
    void should_count_the_refused_calls_when_a_subject_keeps_calling() {
        // Arrange: refusals are recorded, so hammering extends the refusal.
        var limiter = new SlidingWindowRateLimiter(1, Duration.ofMinutes(1), 100, clock);
        limiter.tryAcquire("alice");
        clock.advance(Duration.ofSeconds(40));
        assertThat(limiter.tryAcquire("alice")).isFalse();

        // Act: 70 s after the first call, but only 30 s after the refused one.
        clock.advance(Duration.ofSeconds(30));

        // Assert
        assertThat(limiter.tryAcquire("alice")).isFalse();
    }

    @Test
    void should_bound_the_number_of_tracked_subjects_when_many_subjects_call() {
        // Arrange
        var limiter = new SlidingWindowRateLimiter(1, Duration.ofMinutes(1), 2, clock);
        limiter.tryAcquire("s1");
        limiter.tryAcquire("s2");

        // Act
        limiter.tryAcquire("s3");

        // Assert
        assertThat(limiter.trackedSubjects()).isEqualTo(2);
    }

    @Test
    void should_reject_the_configuration_when_a_value_is_not_positive() {
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(0, Duration.ofMinutes(1), 10, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(1, Duration.ZERO, 10, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(1, Duration.ofMinutes(1), 0, clock))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
