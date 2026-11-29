package ch.poc.remediation.adapter.in.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import ch.poc.remediation.application.port.in.Outcome;
import ch.poc.remediation.application.port.in.RemediationCommand;
import ch.poc.remediation.application.port.in.RemediationResult;
import ch.poc.remediation.application.port.in.ServiceRemediation;
import ch.poc.remediation.application.port.in.ServiceStatusLookup;
import ch.poc.remediation.domain.Caller;
import ch.poc.remediation.domain.RemediationAction;
import ch.poc.remediation.domain.Role;
import ch.poc.remediation.domain.ServiceState;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@ExtendWith(MockitoExtension.class)
class RemediationToolsTest {

    @Mock
    private ServiceStatusLookup statusLookup;

    @Mock
    private ServiceRemediation remediation;

    private RemediationTools tools() {
        return new RemediationTools(statusLookup, remediation, new CallerResolver());
    }

    @AfterEach
    void clear_the_security_context() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(String subject, String... authorities) {
        var jwt = Jwt.withTokenValue("THE-RAW-TOKEN").header("alg", "RS256").subject(subject).claim("azp", "frontend")
            .claim("jti", "jti-42").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext()
            .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(authorities)));
    }

    @Test
    void should_answer_denied_without_calling_a_use_case_when_nobody_is_authenticated() {
        // Act
        var response = tools().restartService("shop-api");

        // Assert
        assertThat(response.outcome()).isEqualTo(Outcome.DENIED);
        then(remediation).shouldHaveNoInteractions();
    }

    @Test
    void should_answer_denied_when_the_authentication_is_not_a_jwt() {
        // Arrange
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", "pw", "ROLE_OPERATOR"));

        // Act
        var response = tools().getServiceStatus("shop-api");

        // Assert
        assertThat(response.outcome()).isEqualTo(Outcome.DENIED);
        then(statusLookup).shouldHaveNoInteractions();
    }

    @Test
    void should_build_the_caller_from_the_identifiers_and_roles_without_the_token() {
        // Arrange
        authenticate("alice", "ROLE_OPERATOR", "ROLE_UNKNOWN", "SCOPE_remediation:write");
        given(remediation.remediate(any())).willReturn(RemediationResult.of(Outcome.DRY_RUN));

        // Act
        var response = tools().restartService("shop-api");

        // Assert
        var captor = ArgumentCaptor.forClass(RemediationCommand.class);
        then(remediation).should().remediate(captor.capture());
        assertThat(captor.getValue().caller())
            .isEqualTo(new Caller("alice", Set.of(Role.OPERATOR), "frontend", "jti-42"));
        assertThat(captor.getValue().caller().toString()).doesNotContain("THE-RAW-TOKEN");
        assertThat(captor.getValue().action()).isEqualTo(new RemediationAction.Restart());
        assertThat(response.outcome()).isEqualTo(Outcome.DRY_RUN);
    }

    @Test
    void should_answer_a_closed_failure_without_the_message_when_a_use_case_throws() {
        // Arrange
        authenticate("alice", "ROLE_OPERATOR");
        given(remediation.remediate(any())).willThrow(new IllegalStateException("jdbc:secret://host password=hunter2"));

        // Act
        var response = tools().restartService("shop-api");

        // Assert
        assertThat(response).isEqualTo(ToolResponse.failure());
        assertThat(response.toString()).doesNotContain("hunter2").doesNotContain("jdbc");
    }

    @Test
    void should_pass_a_missing_replica_count_as_an_invalid_number_when_the_model_omits_it() {
        // Arrange
        authenticate("alice", "ROLE_OPERATOR");
        given(remediation.remediate(any())).willReturn(RemediationResult.of(Outcome.INVALID_INPUT));

        // Act
        tools().scaleService("shop-api", null);

        // Assert
        var captor = ArgumentCaptor.forClass(RemediationCommand.class);
        then(remediation).should().remediate(captor.capture());
        assertThat(captor.getValue().action()).isEqualTo(new RemediationAction.Scale(0));
    }

    @Test
    void should_give_state_and_replicas_when_the_status_is_known() {
        // Arrange
        authenticate("bob", "ROLE_VIEWER");
        given(statusLookup.statusOf(any())).willReturn(new RemediationResult(Outcome.DONE, ServiceState.RUNNING, 2));

        // Act
        var response = tools().getServiceStatus("shop-api");

        // Assert
        assertThat(response).isEqualTo(new ToolResponse(Outcome.DONE, ToolResponse.messageOf(Outcome.DONE),
                ServiceState.RUNNING, 2));
    }

    @Test
    void should_use_a_fixed_text_per_outcome_without_any_placeholder() {
        for (var outcome : Outcome.values()) {
            assertThat(ToolResponse.messageOf(outcome)).isNotBlank().doesNotContain("%", "{", "$");
        }
    }
}
