package ch.poc.remediation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** The same server with {@code remediation.dry-run=false}: the changes really reach the third party. */
@IntegrationTest
@TestPropertySource(properties = "remediation.dry-run=false")
class RemediationLiveIT extends AbstractToolFlowIT {

    @Test
    void should_call_the_target_once_with_the_exchanged_token_when_a_restart_is_requested() {
        // Arrange
        var incoming = operatorToken();
        try (var client = connect(incoming)) {
            // Act
            var reply = client.call("restart_service", Map.of("service", "shop-api"));

            // Assert
            assertThat(reply.outcome()).isEqualTo("DONE");
        }
        target.verify(1, postRequestedFor(urlEqualTo("/services/shop-api/restart"))
            .withHeader("Authorization", equalTo("Bearer " + downstreamToken)));
        assertThat(targetRequests()).hasSize(1);
        assertThat(targetRequests().getFirst().getBodyAsString()).doesNotContain(incoming);
    }

    @Test
    void should_post_the_replicas_when_a_scale_is_requested() {
        // Arrange
        try (var client = connect(operatorToken())) {
            // Act
            var reply = client.call("scale_service", Map.of("service", "billing-api", "replicas", 4));

            // Assert
            assertThat(reply.outcome()).isEqualTo("DONE");
            assertThat(reply.replicas()).isEqualTo(4);
        }
        target.verify(1, postRequestedFor(urlEqualTo("/services/billing-api/scale"))
            .withRequestBody(equalToJson("{\"replicas\":4}"))
            .withHeader("Authorization", equalTo("Bearer " + downstreamToken)));
    }

    @Test
    void should_post_to_the_cache_endpoint_when_the_cache_is_cleared() {
        // Arrange
        try (var client = connect(operatorToken())) {
            // Act
            var reply = client.call("clear_service_cache", Map.of("service", "shop-api"));

            // Assert
            assertThat(reply.outcome()).isEqualTo("DONE");
        }
        target.verify(1, postRequestedFor(urlEqualTo("/services/shop-api/cache/clear")));
    }

    @Test
    void should_not_follow_the_redirect_when_the_target_answers_302() {
        // Arrange
        target.stubFor(post(urlEqualTo("/services/shop-api/restart")).willReturn(aResponse().withStatus(302)
            .withHeader("Location", "/elsewhere")));
        target.stubFor(post(urlEqualTo("/elsewhere")).willReturn(aResponse().withStatus(202)));
        try (var client = connect(operatorToken())) {
            // Act
            var reply = client.call("restart_service", Map.of("service", "shop-api"));

            // Assert
            assertThat(reply.outcome()).isEqualTo("UPSTREAM_UNAVAILABLE");
        }
        target.verify(0, anyRequestedFor(urlEqualTo("/elsewhere")));
        target.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_not_send_the_token_to_another_host_when_the_target_redirects_there() {
        // Arrange: the redirect points to ANOTHER host (the fake identity provider's server, another port)
        idp.stubFor(post(urlEqualTo("/stolen")).willReturn(aResponse().withStatus(202)));
        target.stubFor(post(urlEqualTo("/services/shop-api/restart")).willReturn(aResponse().withStatus(307)
            .withHeader("Location", idpBaseUrl + "/stolen")));
        try (var client = connect(operatorToken())) {
            // Act
            var reply = client.call("restart_service", Map.of("service", "shop-api"));

            // Assert
            assertThat(reply.outcome()).isEqualTo("UPSTREAM_UNAVAILABLE");
        }
        idp.verify(0, anyRequestedFor(urlEqualTo("/stolen")));
        target.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_answer_upstream_unavailable_without_detail_when_the_target_fails_or_is_too_slow() {
        // Arrange
        target.stubFor(post(urlEqualTo("/services/shop-api/restart")).willReturn(aResponse().withStatus(503)
            .withBody("LEAK-FROM-TARGET")));
        target.stubFor(post(urlEqualTo("/services/billing-api/restart")).willReturn(aResponse().withStatus(202)
            .withFixedDelay(5_000)));
        try (var client = connect(operatorToken())) {
            // Act
            var failing = client.call("restart_service", Map.of("service", "shop-api"));
            var slow = client.call("restart_service", Map.of("service", "billing-api"));

            // Assert
            assertThat(failing.outcome()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(slow.outcome()).isEqualTo("UPSTREAM_UNAVAILABLE");
            assertThat(failing.text()).doesNotContain("LEAK");
        }
    }
}
