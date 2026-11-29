package ch.poc.remediation.adapter.out.remediation;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.core.AbstractOAuth2Token;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/**
 * RFC 8693 token exchange against the identity provider (Keycloak standard token exchange V2): the access token of
 * the user, whose audience is this server, is exchanged for a token whose audience is the target service only.
 * <p>
 * This is the manual variant (about 40 lines) that the design allows, chosen because of a test result: with
 * {@code RestClientTokenExchangeTokenResponseClient} of Spring Security, {@code DefaultRestClient} logs the whole
 * form body, {@code subject_token} included, when the logger {@code org.springframework.web.client} is at DEBUG
 * (see {@code NoTokenLeakIT}). Here the body is written as a stream, which Spring does not log. The response is
 * read with the same converter and error handler as Spring's client.
 * <p>
 * Deliberate choices, each proven by a test:
 * <ul>
 * <li>no cache and no {@code OAuth2AuthorizedClientService}: nothing unbounded, no stale token after a revocation;</li>
 * <li>no fallback: when the exchange fails there is no token, and the caller stops (no {@code client_credentials},
 * no token of the user passed on);</li>
 * <li>{@code subject_token_type} is {@code ...:access_token} (Keycloak refuses {@code ...:jwt});</li>
 * <li>exactly one {@code audience}, never a {@code scope} or {@code resource} parameter (no upscoping);</li>
 * <li>client authentication by HTTP Basic, the credentials URL-encoded as RFC 6749 section 2.3.1 requires.</li>
 * </ul>
 */
final class KeycloakTokenExchanger {

    private static final Logger log = LoggerFactory.getLogger(KeycloakTokenExchanger.class);

    static final String GRANT_TYPE = "urn:ietf:params:oauth:grant-type:token-exchange";
    static final String ACCESS_TOKEN_TYPE = "urn:ietf:params:oauth:token-type:access_token";

    private final IdpProperties properties;
    private final RestClient restClient;

    /** @param restClient built with {@link #prepare(RestClient.Builder)} (and explicit timeouts, no redirect) */
    KeycloakTokenExchanger(IdpProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    /** Gives the builder the converter and the error handler of an OAuth 2.0 token endpoint. */
    static RestClient.Builder prepare(RestClient.Builder builder) {
        return builder
            .configureMessageConverters(converters -> {
                converters.addCustomConverter(new FormHttpMessageConverter());
                converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
            })
            .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler());
    }

    /**
     * @return the access token of the target audience, or empty when the exchange failed for whatever reason (the
     *         reason is not reported: the identity provider's error text is not for the model)
     */
    Optional<String> exchange(AbstractOAuth2Token subjectToken) {
        try {
            var form = new LinkedHashMap<String, String>();
            form.put("grant_type", GRANT_TYPE);
            form.put("requested_token_type", ACCESS_TOKEN_TYPE);
            form.put("subject_token", subjectToken.getTokenValue());
            form.put("subject_token_type", ACCESS_TOKEN_TYPE);
            form.put("audience", properties.targetAudience());
            var body = form.entrySet()
                .stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"))
                .getBytes(StandardCharsets.UTF_8);
            OAuth2AccessTokenResponse response = restClient.post()
                .uri(properties.tokenUri())
                .headers(headers -> {
                    headers.setBasicAuth(encode(properties.clientId()), encode(properties.clientSecret()));
                    headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
                    headers.setContentLength(body.length);
                    headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
                })
                // A streamed body: DefaultRestClient does not print it, unlike a MultiValueMap or a String.
                .body(output -> output.write(body))
                .retrieve()
                .body(OAuth2AccessTokenResponse.class);
            var token = response == null ? null : response.getAccessToken().getTokenValue();
            return StringUtils.hasText(token) ? Optional.of(token) : Optional.empty();
        }
        catch (RuntimeException failure) {
            // Class name only: the message may carry the identity provider's description of the error.
            log.warn("Token exchange failed ({})", failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
