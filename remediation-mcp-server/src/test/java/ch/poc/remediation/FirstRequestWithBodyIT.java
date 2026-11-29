package ch.poc.remediation;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Regression of the failure seen in CI against the real Keycloak: the very first request that the server sends to the
 * third party is a POST WITH A BODY ({@code scale_service}). The JDK HTTP client then tries an h2c upgrade of the
 * cleartext connection and the test server answers {@code Received RST_STREAM: Protocol error} (reproduced 167 to 175
 * times out of 200 with a fresh client; 0 out of 200 with HTTP/1.1, or after a body-less request had opened the
 * connection). Both clients of the server are therefore forced to HTTP/1.1.
 * <p>
 * The extra property gives this class a Spring context of its own, so that nothing has warmed the connection of the
 * target client before the test: the order of the tests of other classes must not matter.
 */
@IntegrationTest
@TestPropertySource(properties = {"remediation.dry-run=false", "test.context=first-request-is-a-post-with-a-body"})
class FirstRequestWithBodyIT extends AbstractToolFlowIT {

    @Test
    void should_scale_when_the_first_request_to_the_target_is_a_post_with_a_body() {
        // Arrange
        try (var client = connect(operatorToken())) {
            // Act: nothing was sent to the target before this call
            var reply = client.call("scale_service", Map.of("service", "billing-api", "replicas", 3));

            // Assert
            assertThat(reply.outcome()).as("first request of the context is the scale POST").isEqualTo("DONE");
        }
        target.verify(1, postRequestedFor(urlEqualTo("/services/billing-api/scale"))
            .withRequestBody(equalToJson("{\"replicas\":3}")));
    }
}
