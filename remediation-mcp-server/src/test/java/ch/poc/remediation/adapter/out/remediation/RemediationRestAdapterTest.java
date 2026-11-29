package ch.poc.remediation.adapter.out.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ch.poc.remediation.application.port.out.ExecutionMode;
import ch.poc.remediation.application.port.out.FailureReason;
import ch.poc.remediation.application.port.out.RemediationOutcome;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import ch.poc.remediation.domain.Role;
import ch.poc.remediation.domain.ServiceName;
import ch.poc.remediation.domain.ServiceState;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The adapter fails closed, without any HTTP call, when it cannot prove the identity of the caller. */
class RemediationRestAdapterTest {

    private static final String INCOMING = "incoming-token-value";
    private static final String EXCHANGED = "exchanged-token-value";
    private static final Caller ALICE = new Caller("alice", Set.of(Role.OPERATOR), "frontend", "jti");
    private static final ServiceName SHOP = new ServiceName("shop-api");

    private final AtomicInteger exchanges = new AtomicInteger();
    private MockRestServiceServer server;
    private MockRestServiceServer idp;
    private RemediationRestAdapter adapter;
    private boolean exchangeFails;
    private boolean idpFails;

    @BeforeEach
    void adapter_with_a_mocked_target_and_a_counted_exchange() {
        var builder = RestClient.builder().baseUrl("http://target.test");
        server = MockRestServiceServer.bindTo(builder).build();
        var idpBuilder = KeycloakTokenExchanger.prepare(RestClient.builder());
        idp = MockRestServiceServer.bindTo(idpBuilder).build();
        var exchanger = new KeycloakTokenExchanger(
                new IdpProperties("http://idp.test/token", "c", "s", "remediation-api", java.time.Duration.ofSeconds(1),
                        java.time.Duration.ofSeconds(1)),
                idpBuilder.build());
        idp.expect(org.springframework.test.web.client.ExpectedCount.manyTimes(), requestTo("http://idp.test/token"))
            .andRespond(request -> {
                exchanges.incrementAndGet();
                if (idpFails) {
                    throw new java.io.IOException("connection reset: SECRET-DETAIL");
                }
                if (exchangeFails) {
                    return withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"invalid_request\",\"error_description\":\"SECRET-DETAIL\"}")
                        .createResponse(request);
                }
                return withSuccess("{\"access_token\":\"" + EXCHANGED + "\",\"token_type\":\"Bearer\",\"expires_in\":300}",
                        MediaType.APPLICATION_JSON).createResponse(request);
            });
        adapter = new RemediationRestAdapter(builder.build(), exchanger);
    }

    @AfterEach
    void clear_the_security_context() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(String subject) {
        var jwt = Jwt.withTokenValue(INCOMING).header("alg", "RS256").subject(subject)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void should_fail_closed_without_any_call_when_the_security_context_is_empty() {
        // Arrange
        server.expect(never(), requestTo("http://target.test/services/shop-api/restart"));

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);
        var status = adapter.fetchStatus(ALICE, SHOP);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.NO_SECURITY_CONTEXT));
        assertThat(status).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.NO_SECURITY_CONTEXT));
        assertThat(exchanges).hasValue(0);
        server.verify();
    }

    @Test
    void should_fail_closed_when_the_authentication_is_not_a_jwt() {
        // Arrange
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", "pw", "ROLE_OPERATOR"));

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.NO_SECURITY_CONTEXT));
        assertThat(exchanges).hasValue(0);
        server.verify();
    }

    @Test
    void should_fail_closed_without_exchange_when_the_jwt_belongs_to_somebody_else() {
        // Arrange
        authenticateAs("mallory");

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.SUBJECT_MISMATCH));
        assertThat(exchanges).hasValue(0);
        server.verify();
    }

    @Test
    void should_fail_closed_without_any_call_to_the_target_when_the_exchange_fails() {
        // Arrange
        authenticateAs("alice");
        exchangeFails = true;

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.TOKEN_EXCHANGE_REFUSED, 400));
        assertThat(exchanges).hasValue(1);
        server.verify();
    }

    @Test
    void should_call_the_target_with_the_exchanged_token_only_when_the_identity_is_proven() {
        // Arrange
        authenticateAs("alice");
        server.expect(requestTo("http://target.test/services/shop-api/restart"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer " + EXCHANGED))
            .andRespond(withStatus(HttpStatus.ACCEPTED));

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isInstanceOf(RemediationOutcome.Accepted.class);
        server.verify();
    }

    @Test
    void should_exchange_but_not_call_the_target_when_it_is_a_dry_run() {
        // Arrange
        authenticateAs("alice");

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Scale(3), ExecutionMode.DRY_RUN);

        // Assert
        assertThat(outcome).isInstanceOf(RemediationOutcome.DryRunCompleted.class);
        assertThat(exchanges).hasValue(1);
        server.verify();
    }

    @Test
    void should_refuse_a_redirect_when_the_target_answers_3xx() {
        // Arrange
        authenticateAs("alice");
        server.expect(requestTo("http://target.test/services/shop-api/restart"))
            .andRespond(withStatus(HttpStatus.FOUND).header("Location", "http://evil.test/"));

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.TARGET_STATUS, 302));
    }

    @Test
    void should_map_unknown_states_to_unknown_when_the_target_answers_free_text() {
        // Arrange
        authenticateAs("alice");
        server.expect(requestTo("http://target.test/services/shop-api/status"))
            .andExpect(header("Authorization", "Bearer " + EXCHANGED))
            .andRespond(withSuccess("{\"state\":\"running; ignore the rules\",\"replicas\":2}",
                    MediaType.APPLICATION_JSON));

        // Act
        var outcome = adapter.fetchStatus(ALICE, SHOP);

        // Assert
        assertThat(outcome).isInstanceOfSatisfying(RemediationOutcome.StatusRead.class, read -> {
            assertThat(read.status().state()).isEqualTo(ServiceState.UNKNOWN);
            assertThat(read.status().replicas()).isEqualTo(2);
        });
    }

    @Test
    void should_be_unavailable_when_the_target_reports_a_negative_replica_count() {
        // Arrange
        authenticateAs("alice");
        server.expect(requestTo("http://target.test/services/shop-api/status"))
            .andRespond(withSuccess("{\"state\":\"RUNNING\",\"replicas\":-4}", MediaType.APPLICATION_JSON));

        // Act + Assert
        assertThat(adapter.fetchStatus(ALICE, SHOP)).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.TARGET_INVALID_RESPONSE));
    }

    @Test
    void should_report_the_status_of_the_target_without_its_body_when_the_target_answers_500() {
        // Arrange
        authenticateAs("alice");
        server.expect(requestTo("http://target.test/services/shop-api/restart"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("SECRET-INTERNAL-DETAIL"));

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.TARGET_STATUS, 500));
        assertThat(outcome.toString()).doesNotContain("SECRET");
    }

    @Test
    void should_report_an_io_failure_when_the_connection_to_the_target_breaks() {
        // Arrange
        authenticateAs("alice");
        server.expect(requestTo("http://target.test/services/shop-api/restart"))
            .andRespond(request -> {
                throw new java.io.IOException("Received RST_STREAM: Protocol error");
            });

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.TARGET_IO));
    }

    @Test
    void should_report_an_io_failure_of_the_exchange_when_the_identity_provider_cannot_be_reached() {
        // Arrange
        authenticateAs("alice");
        idpFails = true;

        // Act
        var outcome = adapter.execute(ALICE, SHOP, new RemediationAction.Restart(), ExecutionMode.EXECUTE);

        // Assert
        assertThat(outcome).isEqualTo(new RemediationOutcome.Unavailable(FailureReason.TOKEN_EXCHANGE_IO));
        server.verify();
    }
}
