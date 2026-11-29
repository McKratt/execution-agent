package ch.poc.remediation.configuration;

import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Security of the server. Two separate chains: the health endpoint (open, the only actuator endpoint) and everything
 * else, which is an OAuth 2.0 resource server accepting a JWT in the {@code Authorization: Bearer} header only (the
 * query and form-body parameters are refused by default and nothing here enables them).
 * <p>
 * A token is accepted when its signature (JWKS), issuer, audience (all three from the {@code
 * spring.security.oauth2.resourceserver.jwt.*} properties), expiry and authorized party are right. The 401 carries
 * {@code WWW-Authenticate: Bearer resource_metadata=...} and the metadata of the protected resource (RFC 9728) is
 * served by Spring Security.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ResourceServerProperties.class)
class SecurityConfiguration {

    @Bean
    @Order(1)
    SecurityFilterChain healthChain(HttpSecurity http) {
        http.securityMatcher(EndpointRequest.to("health"))
            .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(csrf -> csrf.disable());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain mcpChain(HttpSecurity http, ResourceServerProperties properties,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri) {
        var jwtConverter = new JwtAuthenticationConverter();
        jwtConverter.setJwtGrantedAuthoritiesConverter(new ClientRolesConverter(properties.clientId()));
        http.authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // No cookie, no session, no browser: CSRF protection has nothing to protect, and it would answer 403
            // instead of 401 to a request without credentials.
            .csrf(csrf -> csrf.disable())
            .oauth2ResourceServer(resourceServer -> resourceServer
                .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter))
                .protectedResourceMetadata(metadata -> metadata
                    .protectedResourceMetadataCustomizer(builder -> builder.authorizationServer(issuerUri)
                        .resourceName("Remediation MCP server")
                        .bearerMethod("header")
                        .tlsClientCertificateBoundAccessTokens(false))));
        return http.build();
    }

    /** {@code exp} is mandatory: by default a JWT without it is accepted (verified by a test). */
    @Bean
    OAuth2TokenValidator<Jwt> expiryRequiredValidator() {
        var validator = new JwtTimestampValidator(Duration.ofSeconds(30));
        validator.setAllowEmptyExpiryClaim(false);
        return validator;
    }

    @Bean
    OAuth2TokenValidator<Jwt> authorizedPartyValidator(ResourceServerProperties properties) {
        return new AuthorizedPartyValidator(properties.authorizedParties());
    }
}
