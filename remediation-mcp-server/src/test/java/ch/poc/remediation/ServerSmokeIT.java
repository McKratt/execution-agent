package ch.poc.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.poc.remediation.support.FakeServers;
import ch.poc.remediation.support.IntegrationTest;
import ch.poc.remediation.support.McpTestClient;
import ch.poc.remediation.support.TestTokens;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.wiremock.spring.InjectWireMock;

@IntegrationTest
class ServerSmokeIT {

    @InjectWireMock(IntegrationTest.IDP)
    WireMockServer idp;

    @LocalServerPort
    int port;

    @Value("${keycloak.base-url}")
    String idpBaseUrl;

    @BeforeEach
    void reset() {
        FakeServers.identityProvider(idp);
    }

    @Test
    void should_list_the_four_tools_when_a_valid_token_is_presented() {
        var tokens = new TestTokens(idpBaseUrl + FakeServers.REALM_PATH);
        try (var client = McpTestClient.connect(port, tokens.valid("alice", "operator"))) {
            var tools = client.listTools().tools();
            tools.forEach(t -> System.out.println("TOOL " + t));
            assertThat(tools).extracting(t -> t.name()).containsExactlyInAnyOrder("get_service_status",
                    "clear_service_cache", "restart_service", "scale_service");
        }
    }
}
