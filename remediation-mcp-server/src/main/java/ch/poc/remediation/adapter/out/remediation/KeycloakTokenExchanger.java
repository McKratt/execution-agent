package ch.poc.remediation.adapter.out.remediation;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import ch.poc.remediation.application.port.out.FailureReason;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.core.AbstractOAuth2Token;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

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

    /** The result of an exchange: the token, or why there is none (closed reason and HTTP status, no text). */
    sealed interface Exchange {

        record Token(String value) implements Exchange {
            @Override
            public String toString() {
                return "Token[***]";
            }
        }

        record Failed(FailureReason reason, @Nullable Integer httpStatus) implements Exchange {
        }
    }

    /** Raised by the status handler: carries the HTTP status and nothing else (the error body is never read). */
    private static final class Refused extends RuntimeException {

        private final int status;

        Refused(int status) {
            super(null, null, false, false);
            this.status = status;
        }
    }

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
            // Any answer that is not a 2xx is a refusal. The body is not read: the identity provider's error text is
            // not for the model, and not for the logs either.
            .defaultStatusHandler(status -> !status.is2xxSuccessful(), (request, response) -> {
                throw new Refused(response.getStatusCode().value());
            });
    }

    /**
     * @return the access token of the target audience, or the closed reason why there is none
     */
    Exchange exchange(AbstractOAuth2Token subjectToken) {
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
            return StringUtils.hasText(token) ? new Exchange.Token(token)
                    : failed(FailureReason.TOKEN_EXCHANGE_INVALID_RESPONSE, null);
        }
        catch (Refused refused) {
            return failed(FailureReason.TOKEN_EXCHANGE_REFUSED, refused.status);
        }
        catch (ResourceAccessException failure) {
            return failed(FailureReason.TOKEN_EXCHANGE_IO, null);
        }
        catch (RestClientException failure) {
            return failed(FailureReason.TOKEN_EXCHANGE_INVALID_RESPONSE, null);
        }
        catch (RuntimeException failure) {
            return failed(FailureReason.UNEXPECTED, null);
        }
    }

    private static Exchange failed(FailureReason reason, @Nullable Integer status) {
        // Reason and status only: an exception message may carry the identity provider's description of the error.
        log.warn("Token exchange failed (reason={}, httpStatus={})", reason, status == null ? "-" : status);
        return new Exchange.Failed(reason, status);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
