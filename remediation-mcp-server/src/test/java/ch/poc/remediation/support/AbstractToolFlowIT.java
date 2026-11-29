package ch.poc.remediation.support;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.wiremock.spring.InjectWireMock;

/**
 * Common ground of the tests that call the tools through a real MCP client: the fake identity provider and the fake
 * third party are reset before each test, the token exchange answers with a known "downstream" token, and each test
 * gets its own users (a fresh {@code sub}) so that the cooldown and the rate limit of one test never touch another.
 */
public abstract class AbstractToolFlowIT {

    @InjectWireMock(IntegrationTest.IDP)
    protected WireMockServer idp;

    @InjectWireMock(IntegrationTest.TARGET)
    protected WireMockServer target;

    @LocalServerPort
    protected int port;

    @Value("${keycloak.base-url}")
    protected String idpBaseUrl;

    protected TestTokens tokens;

    /** The token that the fake identity provider hands out in exchange. */
    protected String downstreamToken;

    @BeforeEach
    void reset_fake_servers() {
        tokens = new TestTokens(idpBaseUrl + FakeServers.REALM_PATH);
        downstreamToken = tokens.downstream("downstream-user");
        FakeServers.identityProvider(idp);
        FakeServers.tokenExchangeReturns(idp, downstreamToken);
        FakeServers.thirdParty(target);
    }

    protected static String freshSub(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    protected String operatorToken() {
        return tokens.valid(freshSub("alice"), "operator");
    }

    protected String viewerToken() {
        return tokens.valid(freshSub("bob"), "viewer");
    }

    protected McpTestClient connect(String token) {
        return McpTestClient.connect(port, token);
    }

    protected List<LoggedRequest> tokenRequests() {
        return idp.findAll(postRequestedFor(urlEqualTo(FakeServers.TOKEN_PATH)));
    }

    protected List<LoggedRequest> targetRequests() {
        return target.findAll(anyRequestedFor(anyUrl()));
    }
}
