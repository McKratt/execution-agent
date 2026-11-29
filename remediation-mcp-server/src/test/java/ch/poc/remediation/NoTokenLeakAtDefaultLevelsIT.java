package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/**
 * The same hostile scenario as in {@link NoTokenLeakIT} (a JWT smuggled into a tool argument behind a valid header)
 * with the logging levels that application.yaml sets, that is, the ones of production: nothing prints it. The extra
 * property gives this class a context of its own, created when the class starts, so that the logging levels of
 * another test's context (Boot re-applies them for each new context) cannot be the ones in force here.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "test.context=default-logging-levels")
class NoTokenLeakAtDefaultLevelsIT extends AbstractToolFlowIT {

    @Autowired
    Environment environment;

    @Test
    void should_pin_the_sensitive_loggers_at_info_when_nothing_overrides_application_yaml() {
        assertThat(List.of("io.modelcontextprotocol", "org.springframework.ai.mcp", "org.springframework.web.client"))
            .allSatisfy(logger -> assertThat(environment.getProperty("logging.level." + logger)).isEqualTo("INFO"));
    }

    @Test
    void should_print_no_token_when_a_jwt_is_smuggled_into_an_argument_at_the_default_levels(CapturedOutput output) {
        // Arrange
        var smuggled = operatorToken();
        var viewer = viewerToken();
        try (var client = connect(operatorToken()); var viewerClient = connect(viewer)) {
            // Act
            client.call("restart_service", Map.of("service", smuggled));
            client.call("get_service_status", Map.of("service", "shop-api"));
            viewerClient.call("restart_service", Map.of("service", "shop-api"));
        }

        // Assert
        var text = output.getAll();
        assertThat(text).contains("audit at=");
        assertThat(text).doesNotContain(smuggled).doesNotContain(viewer).doesNotContain(downstreamToken);
        assertThat(text).doesNotContain("eyJ");
    }
}
