package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.poc.remediation.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.Shutdown;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.ConfigurableApplicationContext;

/** What the server insists on at start-up: it refuses to start misconfigured, and it is set to stop gracefully. */
@IntegrationTest
class StartupIT {

    @Autowired
    ServerProperties serverProperties;

    @Autowired
    ConfigurableApplicationContext context;

    @Test
    void should_shut_down_gracefully_when_the_application_stops() {
        assertThat(serverProperties.getShutdown()).isEqualTo(Shutdown.GRACEFUL);
        assertThat(context.getEnvironment().getProperty("server.shutdown")).isEqualTo("graceful");
    }

    @Test
    void should_expose_no_actuator_endpoint_but_health_when_it_starts() {
        assertThat(context.getEnvironment().getProperty("management.endpoints.web.exposure.include"))
            .isEqualTo("health");
    }

    @Test
    void should_refuse_to_start_when_the_client_secret_is_not_set() {
        assertThatThrownBy(() -> start("--remediation.idp.client-secret="))
            .hasStackTraceContaining("remediation.idp.client-secret");
    }

    @Test
    void should_refuse_to_start_when_the_allowlist_has_a_bad_service_name() {
        assertThatThrownBy(() -> start("--remediation.idp.client-secret=not-a-real-secret",
                "--remediation.services=shop-api,../etc"))
            .hasStackTraceContaining("remediation.services[1]");
    }

    /** Starts the real application; command-line properties beat application.yaml. */
    private static void start(String... overrides) {
        var args = new java.util.ArrayList<>(java.util.List.of("--server.port=0",
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/x",
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/jwks"));
        args.addAll(java.util.List.of(overrides));
        try (var ignored = new SpringApplicationBuilder(RemediationMcpServerApplication.class)
            .run(args.toArray(String[]::new))) {
            // started: the assertion of the test expects a failure before getting here
        }
    }
}
