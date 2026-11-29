package ch.poc.agentmonitoring.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;

/**
 * Unit tests of {@link MonitoringPropertiesMapper}: field mapping and fail-fast validation.
 */
class MonitoringPropertiesMapperTest {

    @Test
    void should_map_every_target_field_when_properties_are_valid() {
        MonitoringProperties properties = properties(target("shop", 200, "\"status\":\"UP\"", List.of("/api/status")),
                target("billing", 204, null, List.of()));

        MonitoredTargets targets = MonitoringPropertiesMapper.toDomain(properties);

        assertThat(targets.all()).hasSize(2);
        MonitoredTarget shop = targets.byName("shop").orElseThrow();
        assertThat(shop.baseUrl()).isEqualTo(URI.create("https://shop.example.com"));
        assertThat(shop.checkPaths()).containsExactly("/actuator/health");
        assertThat(shop.allowedPaths()).containsExactly("/api/status");
        assertThat(shop.checkPolicy().expectedStatus()).isEqualTo(200);
        assertThat(shop.checkPolicy().maxLatency()).isEqualTo(Duration.ofSeconds(2));
        assertThat(shop.checkPolicy().expectedBodyContains()).isEqualTo("\"status\":\"UP\"");
        assertThat(shop.checkPolicy().expectHealthUp()).isTrue();
        assertThat(shop.recipientEmails()).containsExactly("user1@example.com", "user2@example.com");
    }

    @Test
    void should_use_check_paths_as_allowed_paths_when_allowed_paths_are_empty() {
        MonitoredTargets targets = MonitoringPropertiesMapper.toDomain(properties(target("billing", 204, " ", List.of())));

        MonitoredTarget billing = targets.byName("billing").orElseThrow();
        assertThat(billing.allowedPaths()).containsExactly("/actuator/health");
        assertThat(billing.checkPolicy().expectedBodyContains()).isNull();
    }

    @Test
    void should_fail_fast_when_expected_status_is_invalid() {
        MonitoringProperties properties = properties(target("shop", 42, null, List.of()));

        assertThatThrownBy(() -> MonitoringPropertiesMapper.toDomain(properties))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shop");
    }

    @Test
    void should_fail_fast_when_target_names_are_duplicated() {
        MonitoringProperties properties = properties(target("shop", 200, null, List.of()),
                target("shop", 200, null, List.of()));

        assertThatThrownBy(() -> MonitoringPropertiesMapper.toDomain(properties))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static MonitoringProperties.Target target(String name, int expectedStatus, String expectedBodyContains,
            List<String> allowedPaths) {
        return new MonitoringProperties.Target(name, URI.create("https://" + name + ".example.com"), "monitor",
                "secret", List.of("/actuator/health"), allowedPaths, expectedStatus, Duration.ofSeconds(2),
                expectedBodyContains, true, List.of("user1@example.com", "user2@example.com"), Duration.ofSeconds(1),
                Duration.ofSeconds(3));
    }

    private static MonitoringProperties properties(MonitoringProperties.Target... targets) {
        return new MonitoringProperties(Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofMinutes(30),
                Duration.ofHours(1), 20, new MonitoringProperties.Scheduler(true), new MonitoringProperties.Http(16384),
                new MonitoringProperties.Ai(new MonitoringProperties.Ai.Guardrail("guardrail", "1", true), 10),
                new MonitoringProperties.Notifications("agent@example.com", true, 150, 4000), List.of(targets));
    }
}
