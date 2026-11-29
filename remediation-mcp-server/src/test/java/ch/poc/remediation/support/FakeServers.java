package ch.poc.remediation.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;

/** Stubs of the fake identity provider (Keycloak) and of the fake third-party service. */
public final class FakeServers {

    public static final String REALM_PATH = "/realms/remediation";
    public static final String JWKS_PATH = REALM_PATH + "/protocol/openid-connect/certs";
    public static final String TOKEN_PATH = REALM_PATH + "/protocol/openid-connect/token";

    private FakeServers() {
    }

    /** Resets the fake identity provider and serves the public keys. */
    public static void identityProvider(WireMockServer idp) {
        idp.resetAll();
        idp.stubFor(get(urlEqualTo(JWKS_PATH)).willReturn(aResponse().withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(TestTokens.jwksJson())));
    }

    /** The token endpoint exchanges whatever it receives for {@code exchangedToken}. */
    public static void tokenExchangeReturns(WireMockServer idp, String exchangedToken) {
        idp.stubFor(post(urlEqualTo(TOKEN_PATH)).willReturn(aResponse().withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody("""
                    {"access_token":"%s","issued_token_type":"urn:ietf:params:oauth:token-type:access_token",\
                    "token_type":"Bearer","expires_in":300}""".formatted(exchangedToken))));
    }

    /** Resets the fake third party and gives it a plausible behaviour for every service of the allowlist. */
    public static void thirdParty(WireMockServer target) {
        target.resetAll();
        for (var service : new String[] {"shop-api", "billing-api"}) {
            target.stubFor(get(urlEqualTo("/services/" + service + "/status")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"state\":\"DEGRADED\",\"replicas\":3}")));
            for (var action : new String[] {"restart", "cache/clear", "scale"}) {
                target.stubFor(post(urlEqualTo("/services/" + service + "/" + action))
                    .willReturn(aResponse().withStatus(202)));
            }
        }
    }
}
