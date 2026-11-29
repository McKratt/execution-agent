package ch.poc.agentmonitoring.application.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Unit tests of the path allowlist of {@link MonitoredTarget}, the single allowlist
 * implementation used by the AI fetch tool.
 */
class MonitoredTargetTest {

    private static final CheckPolicy POLICY = new CheckPolicy(200, Duration.ofSeconds(2), null, true);

    private final MonitoredTarget target = new MonitoredTarget("shop", URI.create("https://shop.example.com"),
            List.of("/actuator/health"), List.of("/actuator/health", "/actuator/metrics/", "/api/status"), POLICY,
            List.of("user@example.com"));

    @Test
    void should_allow_path_when_it_equals_an_allowed_prefix() {
        assertThat(target.isPathAllowed("/actuator/health")).isTrue();
        assertThat(target.isPathAllowed("/actuator/metrics")).isTrue();
        assertThat(target.isPathAllowed("/api/status")).isTrue();
    }

    @Test
    void should_allow_path_when_it_is_below_an_allowed_prefix() {
        assertThat(target.isPathAllowed("/actuator/health/db")).isTrue();
        assertThat(target.isPathAllowed("/actuator/health/")).isTrue();
        assertThat(target.isPathAllowed("/actuator/metrics/jvm.memory.used")).isTrue();
    }

    @Test
    void should_allow_path_when_it_has_a_simple_query_string() {
        assertThat(target.isPathAllowed("/actuator/metrics/http.server.requests?tag=status:500")).isTrue();
        assertThat(target.isPathAllowed("/api/status?verbose=true&lang=en")).isTrue();
    }

    @Test
    void should_refuse_path_when_prefix_does_not_end_on_a_segment_boundary() {
        assertThat(target.isPathAllowed("/actuator/healthz")).isFalse();
        assertThat(target.isPathAllowed("/actuator/health-internal")).isFalse();
        assertThat(target.isPathAllowed("/api/statusx")).isFalse();
    }

    @Test
    void should_refuse_path_when_it_is_not_covered_by_any_prefix() {
        assertThat(target.isPathAllowed("/actuator/env")).isFalse();
        assertThat(target.isPathAllowed("/")).isFalse();
    }

    @Test
    void should_refuse_path_when_it_is_not_relative_to_the_base_url() {
        for (String path : Arrays.asList("actuator/health", "//evil.example.com/actuator/health",
                "http://evil.example.com/actuator/health", "https:/actuator/health",
                "file:///etc/passwd", "evil.example.com/actuator/health")) {
            assertThat(target.isPathAllowed(path)).as(path).isFalse();
        }
    }

    @Test
    void should_refuse_path_when_it_contains_a_double_slash_anywhere() {
        for (String path : Arrays.asList("/actuator//health", "/actuator/health//db", "/actuator/health//",
                "/actuator/metrics//jvm.memory.used?tag=area:heap")) {
            assertThat(target.isPathAllowed(path)).as(path).isFalse();
        }
    }

    @Test
    void should_refuse_path_when_it_contains_traversal_or_encoding() {
        for (String path : Arrays.asList("/actuator/health/../env", "/actuator/health/..",
                "/actuator/health/./db", "/actuator/health/%2e%2e/env", "/actuator/health/%2E%2E/env",
                "/actuator/health\\..\\env", "/actuator/health/db?x=%0d%0a")) {
            assertThat(target.isPathAllowed(path)).as(path).isFalse();
        }
    }

    @Test
    void should_refuse_path_when_it_contains_user_info_fragment_or_unsafe_characters() {
        for (String path : Arrays.asList("/actuator/health@evil.example.com", "/actuator/health#fragment",
                "/actuator/health db", "/actuator/health\r\nHost: evil", "/actuator/health?x=<script>",
                "/actuator/health?next=http://evil.example.com")) {
            assertThat(target.isPathAllowed(path)).as(path).isFalse();
        }
    }

    @Test
    void should_refuse_path_when_it_is_null_empty_or_too_long() {
        assertThat(target.isPathAllowed(null)).isFalse();
        assertThat(target.isPathAllowed("")).isFalse();
        String tooLong = "/actuator/health/" + "a".repeat(MonitoredTarget.MAX_PATH_LENGTH);
        assertThat(target.isPathAllowed(tooLong)).isFalse();
    }

    @Test
    void should_use_check_paths_as_allowlist_when_allowed_paths_are_empty() {
        MonitoredTarget withoutAllowedPaths = new MonitoredTarget("shop", URI.create("https://shop.example.com"),
                List.of("/actuator/health"), List.of(), POLICY, List.of());

        assertThat(withoutAllowedPaths.allowedPaths()).containsExactly("/actuator/health");
        assertThat(withoutAllowedPaths.isPathAllowed("/actuator/health/db")).isTrue();
        assertThat(withoutAllowedPaths.isPathAllowed("/api/status")).isFalse();
    }

    @Test
    void should_reject_target_when_base_url_is_not_http() {
        assertThatThrownBy(() -> new MonitoredTarget("shop", URI.create("ftp://shop.example.com"),
                List.of("/actuator/health"), List.of(), POLICY, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void should_reject_target_when_check_path_is_not_relative() {
        assertThatThrownBy(() -> new MonitoredTarget("shop", URI.create("https://shop.example.com"),
                List.of("//evil.example.com/health"), List.of(), POLICY, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
