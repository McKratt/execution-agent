package ch.poc.agentmonitoring.adapter.out.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.BasicCredentials;

import ch.poc.agentmonitoring.application.domain.model.FetchResult;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTarget;
import ch.poc.agentmonitoring.application.domain.model.MonitoredTargets;
import ch.poc.agentmonitoring.application.domain.model.ProbeResult;
import ch.poc.agentmonitoring.application.port.out.TargetHttpClient;
import ch.poc.agentmonitoring.application.port.out.TargetProbe;

/**
 * Integration tests of the outgoing HTTP adapter against WireMock (target {@code shop} of the
 * {@code it} profile: Basic {@code monitor}/{@code it-secret}, read timeout 2 s, 16 KB cap).
 */
@SpringBootTest
@ActiveProfiles("it")
@EnableWireMock
class HttpAdapterIT {

    private static final String HEALTH = "/actuator/health";

    @InjectWireMock
    WireMockServer wireMock;

    @Autowired
    TargetProbe targetProbe;

    @Autowired
    TargetHttpClient targetHttpClient;

    @Autowired
    MonitoredTargets monitoredTargets;

    @Test
    void should_send_basic_credentials_when_probing_target() {
        wireMock.stubFor(get(urlEqualTo(HEALTH)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"status\":\"UP\"}")));

        ProbeResult result = targetProbe.probe(shop(), HEALTH);

        assertThat(result.statusCode()).isEqualTo(200);
        assertThat(result.bodyExcerpt()).isEqualTo("{\"status\":\"UP\"}");
        assertThat(result.transportError()).isNull();
        wireMock.verify(1, getRequestedFor(urlEqualTo(HEALTH))
                .withBasicAuth(new BasicCredentials("monitor", "it-secret")));
    }

    @Test
    void should_send_basic_credentials_when_fetching_allowed_path() {
        wireMock.stubFor(get(urlPathEqualTo("/actuator/metrics/http.server.requests")).willReturn(aResponse()
                .withStatus(200).withHeader("Content-Type", "application/json").withBody("{\"name\":\"x\"}")));

        FetchResult result = targetHttpClient.get("shop", "/actuator/metrics/http.server.requests?tag=status:500");

        assertThat(result.status()).isEqualTo(FetchResult.Status.OK);
        assertThat(result.httpStatus()).isEqualTo(200);
        assertThat(result.body()).isEqualTo("{\"name\":\"x\"}");
        wireMock.verify(1, getRequestedFor(urlEqualTo("/actuator/metrics/http.server.requests?tag=status:500"))
                .withBasicAuth(new BasicCredentials("monitor", "it-secret")));
    }

    @Test
    void should_reject_path_without_any_request_when_path_is_not_allowed() {
        wireMock.stubFor(get(anyUrl()).willReturn(aResponse().withStatus(200).withBody("secret")));

        for (String path : new String[] { "/actuator/env", "/actuator/healthz", "/actuator/health/../env",
                "//evil.example.com/actuator/health", "http://evil.example.com/actuator/health",
                "/actuator/health@evil.example.com", "/actuator/health/%2e%2e/env", "actuator/health" }) {
            FetchResult result = targetHttpClient.get("shop", path);

            assertThat(result.status()).as(path).isEqualTo(FetchResult.Status.PATH_NOT_ALLOWED);
            assertThat(result.body()).as(path).isEmpty();
        }
        wireMock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_reject_without_any_request_when_target_is_unknown() {
        FetchResult result = targetHttpClient.get("other", HEALTH);

        assertThat(result.status()).isEqualTo(FetchResult.Status.UNKNOWN_TARGET);
        wireMock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_truncate_body_when_response_exceeds_cap() {
        wireMock.stubFor(get(urlEqualTo("/api/status")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/plain").withBody("a".repeat(20_000))));

        FetchResult result = targetHttpClient.get("shop", "/api/status");

        assertThat(result.status()).isEqualTo(FetchResult.Status.OK);
        assertThat(result.body()).hasSize(16_384);
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void should_cap_probe_body_excerpt_when_response_exceeds_cap() {
        wireMock.stubFor(get(urlEqualTo(HEALTH)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("b".repeat(20_000))));

        ProbeResult result = targetProbe.probe(shop(), HEALTH);

        assertThat(result.bodyExcerpt()).hasSize(16_384);
    }

    @Test
    void should_not_follow_redirect_when_target_answers_with_3xx() {
        wireMock.stubFor(get(urlEqualTo("/api/status")).willReturn(aResponse().withStatus(302)
                .withHeader("Location", "/actuator/env").withHeader("Content-Type", "text/plain").withBody("moved")));
        wireMock.stubFor(get(urlEqualTo("/actuator/env")).willReturn(aResponse().withStatus(200).withBody("secret")));

        FetchResult result = targetHttpClient.get("shop", "/api/status");

        assertThat(result.status()).isEqualTo(FetchResult.Status.OK);
        assertThat(result.httpStatus()).isEqualTo(302);
        wireMock.verify(0, getRequestedFor(urlEqualTo("/actuator/env")));
    }

    @Test
    void should_omit_body_when_content_is_not_text() {
        wireMock.stubFor(get(urlEqualTo("/api/status")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/octet-stream").withBody(new byte[] { 1, 2, 3 })));

        FetchResult result = targetHttpClient.get("shop", "/api/status");

        assertThat(result.status()).isEqualTo(FetchResult.Status.OK);
        assertThat(result.body()).isEqualTo(RestClientTargetHttpClient.NON_TEXT_PLACEHOLDER);
    }

    @Test
    void should_report_transport_error_when_target_is_slower_than_read_timeout() {
        wireMock.stubFor(get(urlEqualTo(HEALTH)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"status\":\"UP\"}").withFixedDelay(3_000)));

        ProbeResult result = targetProbe.probe(shop(), HEALTH);

        assertThat(result.reachable()).isFalse();
        assertThat(result.statusCode()).isNull();
        assertThat(result.transportError()).isNotNull();
        assertThat(result.transportError()).doesNotContain("it-secret");
    }

    @Test
    void should_report_error_when_fetch_is_slower_than_read_timeout() {
        wireMock.stubFor(get(urlEqualTo("/api/status")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/plain").withBody("late").withFixedDelay(3_000)));

        FetchResult result = targetHttpClient.get("shop", "/api/status");

        assertThat(result.status()).isEqualTo(FetchResult.Status.ERROR);
        assertThat(result.detail()).startsWith("request failed: ");
    }

    private MonitoredTarget shop() {
        return monitoredTargets.byName("shop").orElseThrow();
    }
}
