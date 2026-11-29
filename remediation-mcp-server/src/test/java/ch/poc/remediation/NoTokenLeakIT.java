package ch.poc.remediation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.FakeServers;
import ch.poc.remediation.support.IntegrationTest;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/**
 * No token and no secret in the logs, with the loggers that could print them at DEBUG: without the DEBUG level this
 * test would be green for nothing, so it also checks that the DEBUG output really is there.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "logging.level.org.springframework.security=DEBUG",
        "logging.level.org.springframework.web=DEBUG",
        "logging.level.org.springframework.web.client=DEBUG",
        "logging.level.org.springframework.ai.mcp=DEBUG",
        "logging.level.io.modelcontextprotocol=DEBUG",
        "logging.level.jdk.httpclient=DEBUG",
        "logging.level.jdk.internal.httpclient=DEBUG",
        "logging.level.remediation.audit=INFO"})
class NoTokenLeakIT extends AbstractToolFlowIT {

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.test.web.servlet.client.RestTestClient restClient;

    private static final Pattern A_JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{10,}\\.");

    @Test
    void should_print_no_token_and_no_secret_when_calls_succeed_fail_and_are_refused(CapturedOutput output) {
        // Arrange
        var operator = operatorToken();
        var viewer = viewerToken();
        try (var operatorClient = connect(operator); var viewerClient = connect(viewer)) {
            // Act: success, refusal by the policy, then a failing token exchange
            operatorClient.call("get_service_status", Map.of("service", "shop-api"));
            operatorClient.call("restart_service", Map.of("service", "shop-api"));
            viewerClient.call("restart_service", Map.of("service", "shop-api"));
            idp.stubFor(post(urlEqualTo(FakeServers.TOKEN_PATH)).willReturn(aResponse().withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":\"invalid_request\",\"error_description\":\"subject_token " + operator + "\"}")));
            operatorClient.call("clear_service_cache", Map.of("service", "shop-api"));
        }
        // and REFUSED tokens, really sent: Spring Security logs the failed authentication at DEBUG
        var now = java.time.Instant.now();
        var refused = java.util.List.of(
                tokens.hs256(tokens.validClaims("mallory", "operator").build()),
                tokens.unsecured(tokens.validClaims("mallory", "operator").build()),
                tokens.with("mallory", "operator", c -> c.expirationTime(java.util.Date.from(now.minusSeconds(3600)))),
                tokens.with("mallory", "operator", c -> c.audience(java.util.List.of("remediation-api"))),
                tokens.signedByAnotherKey(tokens.validClaims("mallory", "operator").build()));
        for (var token : refused) {
            restClient.post()
                .uri("/mcp")
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json, text/event-stream")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        }

        // Assert: DEBUG output is really there (the check is not trivially green) ...
        var text = output.getAll();
        assertThat(text).contains("DEBUG").contains("org.springframework.security");
        assertThat(text).contains("audit at=").contains("decision=DENIED").contains("decision=DRY_RUN");
        // ... and holds none of the secrets
        assertThat(text).doesNotContain(operator)
            .doesNotContain(viewer)
            .doesNotContain(downstreamToken)
            .doesNotContain("it-client-secret-0000-not-real");
        assertThat(refused).allSatisfy(token -> assertThat(text).doesNotContain(token));
        // the refusals went through the authentication filter (the DEBUG path that could print the token)
        assertThat(text).contains("Failed to authenticate since the JWT was invalid");
        assertThat(A_JWT.matcher(text).find()).as("no JWT-looking string in the output").isFalse();
        // the base64 of "client:secret" (Basic header) is not there either
        assertThat(text).doesNotContain(java.util.Base64.getEncoder()
            .encodeToString("remediation-mcp-server:it-client-secret-0000-not-real".getBytes()));
    }

    @Test
    void should_write_one_audit_line_per_decision_with_identifiers_only(CapturedOutput output) {
        // Arrange
        var sub = freshSub("carol");
        var token = tokens.valid(sub, "viewer");
        try (var client = connect(token)) {
            // Act
            client.call("restart_service", Map.of("service", "shop-api"));
        }

        // Assert
        var line = output.getAll().lines().filter(l -> l.contains("audit at=") && l.contains("sub=" + sub)).findFirst();
        assertThat(line).isPresent();
        assertThat(line.get()).contains("azp=frontend", "action=RESTART", "service=-", "decision=DENIED",
                "downstream=NOT_CALLED", "jti=").doesNotContain(token);
    }

    /**
     * Known limit, observed here: a host that wrongly puts a JWT in a tool argument, WITH a valid Authorization header,
     * gets it into the server's log when the MCP SDK logs at DEBUG ({@code io.modelcontextprotocol.modern.JsonRpc}
     * prints each received JSON-RPC message; the STREAMABLE fallback has the same flaw in
     * {@code io.modelcontextprotocol.spec.McpSchema}). Nothing else prints it. That is why application.yaml pins these loggers
     * at INFO and the README forbids DEBUG in production; see {@link NoTokenLeakAtDefaultLevelsIT} for the default.
     */
    @Test
    void should_show_that_only_the_mcp_sdk_prints_a_jwt_given_as_an_argument_when_it_logs_at_debug(
            CapturedOutput output) {
        // Arrange: the header is valid, so the request passes the security and reaches the MCP layer. The smuggled
        // value is a canary that does not look like a JWT: this test makes the SDK print it on purpose, and the CI
        // refuses any JWT-looking string in the test output.
        var smuggled = "CANARY-SMUGGLED-TOKEN-0123456789abcdef";
        try (var client = connect(operatorToken())) {
            // Act
            var reply = client.call("restart_service", Map.of("service", smuggled));
            assertThat(reply.outcome()).isEqualTo("INVALID_INPUT");
        }

        // Assert: the lines that hold the smuggled token, written by threads of the SERVER (not the test's client)
        var serverLoggers = output.getAll().lines()
            .filter(line -> line.contains(smuggled) && line.contains("-exec-"))
            .map(line -> line.split("\\s+", 8)[6])
            .distinct()
            .toList();
        assertThat(serverLoggers).containsExactly("io.modelcontextprotocol.modern.JsonRpc");
    }
}
