package ch.poc.remediation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.FakeServers;
import ch.poc.remediation.support.IntegrationTest;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.TestPropertySource;

/**
 * When the token exchange fails, in any way, nothing reaches the third party, nothing falls back to another
 * identity, and the model only gets a closed answer. Runs with dry-run off so that a leak would be a real POST.
 */
@IntegrationTest
@TestPropertySource(properties = {"remediation.dry-run=false", "remediation.idp.read-timeout=PT1S"})
class TokenExchangeFailureIT extends AbstractToolFlowIT {

    private static final String LEAK = "KEYCLOAK-ERROR-DESCRIPTION-LEAK";

    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of("400 invalid_request", aResponse().withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\":\"invalid_request\",\"error_description\":\"" + LEAK + "\"}")),
                Arguments.of("401 invalid_client", aResponse().withStatus(401)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\":\"invalid_client\",\"error_description\":\"" + LEAK + "\"}")),
                Arguments.of("403 access_denied", aResponse().withStatus(403)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\":\"access_denied\",\"error_description\":\"" + LEAK + "\"}")),
                Arguments.of("503", aResponse().withStatus(503).withBody(LEAK)),
                Arguments.of("timeout", aResponse().withStatus(200).withFixedDelay(3_000)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"access_token\":\"late\",\"token_type\":\"Bearer\",\"expires_in\":300}")),
                Arguments.of("200 with an empty body", aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json").withBody("")),
                Arguments.of("200 with garbage", aResponse().withStatus(200).withBody(LEAK)),
                Arguments.of("200 without access token", aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json").withBody("{\"token_type\":\"Bearer\"}")),
                Arguments.of("200 with an empty access token", aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"access_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}")));
    }

    @ParameterizedTest(name = "no call to the target when the token endpoint answers: {0}")
    @MethodSource("failures")
    void should_stop_before_the_target_and_answer_closed_when_the_exchange_fails(String name,
            ResponseDefinitionBuilder answer) {
        // Arrange
        idp.stubFor(post(urlEqualTo(FakeServers.TOKEN_PATH)).willReturn(answer));
        try (var client = connect(operatorToken())) {
            // Act
            var status = client.call("get_service_status", Map.of("service", "shop-api"));
            var restart = client.call("restart_service", Map.of("service", "shop-api"));

            // Assert
            assertThat(status.outcome()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(restart.outcome()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(status.text() + restart.text()).doesNotContain(LEAK).doesNotContain("late");
            assertThat(status.json().propertyNames()).containsExactlyInAnyOrder("outcome", "message", "state",
                    "replicas");
        }
        target.verify(0, anyRequestedFor(anyUrl()));
        // never another grant than the token exchange
        assertThat(tokenRequests()).isNotEmpty()
            .allSatisfy(request -> assertThat(request.getBodyAsString()).doesNotContain("client_credentials")
                .contains("token-exchange"));
    }
}
