package ch.poc.remediation.adapter.out.remediation;

import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.RestClientTokenExchangeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/**
 * RFC 8693 token exchange against the identity provider (Keycloak standard token exchange V2): the access token of
 * the user, whose audience is this server, is exchanged for a token whose audience is the target service only.
 * <p>
 * Deliberate choices, each proven by a test:
 * <ul>
 * <li>no cache and no {@code OAuth2AuthorizedClientService}: nothing unbounded, no stale token after a revocation;</li>
 * <li>no fallback: when the exchange fails there is no token, and the caller stops (no {@code client_credentials},
 * no token of the user passed on);</li>
 * <li>{@code subject_token_type} is forced to {@code ...:access_token} (Keycloak refuses {@code ...:jwt}, which
 * Spring sends for a {@code Jwt});</li>
 * <li>exactly one {@code audience} and never a {@code scope} parameter (no upscoping);</li>
 * <li>client authentication by HTTP Basic.</li>
 * </ul>
 */
final class KeycloakTokenExchanger {

    private static final Logger log = LoggerFactory.getLogger(KeycloakTokenExchanger.class);

    static final String ACCESS_TOKEN_TYPE = "urn:ietf:params:oauth:token-type:access_token";

    private final ClientRegistration registration;
    private final OAuth2AccessTokenResponseClient<TokenExchangeGrantRequest> responseClient;

    /**
     * @param builder built from the injected {@code RestClient.Builder}, with explicit timeouts and no redirect;
     *                   it is given the converters and the error handler the OAuth2 token endpoint needs
     */
    KeycloakTokenExchanger(IdpProperties properties, RestClient.Builder builder) {
        this(registrationOf(properties), responseClientOf(properties, builder));
    }

    KeycloakTokenExchanger(ClientRegistration registration,
            OAuth2AccessTokenResponseClient<TokenExchangeGrantRequest> responseClient) {
        this.registration = registration;
        this.responseClient = responseClient;
    }

    /**
     * @return the access token of the target audience, or empty when the exchange failed for whatever reason (the
     *         reason is not reported: the identity provider's error text is not for the model)
     */
    Optional<String> exchange(OAuth2Token subjectToken) {
        try {
            OAuth2AccessTokenResponse response = responseClient
                .getTokenResponse(new TokenExchangeGrantRequest(registration, subjectToken, null));
            var token = response.getAccessToken().getTokenValue();
            return StringUtils.hasText(token) ? Optional.of(token) : Optional.empty();
        }
        catch (RuntimeException failure) {
            // Class name only: the message may carry the identity provider's description of the error.
            log.warn("Token exchange failed ({})", failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static ClientRegistration registrationOf(IdpProperties properties) {
        return ClientRegistration.withRegistrationId("remediation-idp")
            .clientId(properties.clientId())
            .clientSecret(properties.clientSecret())
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE)
            .tokenUri(properties.tokenUri())
            .build();
    }

    private static OAuth2AccessTokenResponseClient<TokenExchangeGrantRequest> responseClientOf(
            IdpProperties properties, RestClient.Builder builder) {
        var restClient = builder
            .configureMessageConverters(converters -> {
                converters.addCustomConverter(new FormHttpMessageConverter());
                converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
            })
            .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
            .build();
        var client = new RestClientTokenExchangeTokenResponseClient();
        client.setRestClient(restClient);
        client.addParametersConverter(request -> {
            var parameters = new LinkedMultiValueMap<String, String>();
            parameters.add(OAuth2ParameterNames.AUDIENCE, properties.targetAudience());
            return parameters;
        });
        client.setParametersCustomizer(
                parameters -> parameters.set(OAuth2ParameterNames.SUBJECT_TOKEN_TYPE, ACCESS_TOKEN_TYPE));
        return client;
    }
}
