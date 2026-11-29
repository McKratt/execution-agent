package ch.poc.remediation.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class RemediationPropertiesTest {

    private static final RemediationProperties.RateLimit LIMIT = new RemediationProperties.RateLimit(20,
            Duration.ofMinutes(1));

    @Test
    void should_build_the_allowlist_when_the_services_are_valid() {
        // Arrange
        var properties = new RemediationProperties(true, List.of("shop-api", "billing-api"), 10, Duration.ofMinutes(1),
                LIMIT);

        // Act + Assert
        assertThat(properties.allowedServices()).extracting(service -> service.value())
            .containsExactlyInAnyOrder("shop-api", "billing-api");
    }

    @Test
    void should_refuse_to_start_when_the_allowlist_is_empty_or_holds_an_invalid_name() {
        assertThatThrownBy(() -> new RemediationProperties(true, List.of(), 10, Duration.ofMinutes(1), LIMIT))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RemediationProperties(true, List.of("ok", "Not Valid"), 10, Duration.ofMinutes(1),
                LIMIT))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("services[1]")
            .hasMessageNotContaining("Not Valid");
    }

    @Test
    void should_refuse_to_start_when_a_limit_is_not_positive() {
        assertThatThrownBy(() -> new RemediationProperties(true, List.of("ok"), 0, Duration.ofMinutes(1), LIMIT))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RemediationProperties(true, List.of("ok"), 1, Duration.ofMinutes(1),
                new RemediationProperties.RateLimit(0, Duration.ofMinutes(1))))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
