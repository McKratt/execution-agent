package ch.poc.remediation.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;

/**
 * Use case test of the whole server on a random port, with a fake identity provider (JWKS and token endpoint) and a
 * fake third-party service, both WireMock servers whose base URLs are published as properties (see
 * {@code application-it.yaml}). Tests share one Spring context as long as their properties are the same.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("it")
@EnableWireMock({
        @ConfigureWireMock(name = IntegrationTest.IDP, baseUrlProperties = "keycloak.base-url"),
        @ConfigureWireMock(name = IntegrationTest.TARGET, baseUrlProperties = "remediation.target.base-url")})
public @interface IntegrationTest {

    String IDP = "keycloak";
    String TARGET = "target";
}
