package ch.poc.remediation.support;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/** Talks to the real Keycloak's token endpoint, like the front end (password grant, tests only) and the server do. */
public final class KeycloakClient {

    /** Status and parsed JSON body of a token endpoint answer. */
    public record Answer(HttpStatusCode status, Map<String, Object> body) {

        public String accessToken() {
            return (String) body.get("access_token");
        }
    }

    private final RestClient http = RestClient.create();
    private final String tokenEndpoint;

    public KeycloakClient(String tokenEndpoint) {
        this.tokenEndpoint = tokenEndpoint;
    }

    /** Password grant on a public client of the realm (labelled "tests / local only" in the realm). */
    public String login(String clientId, String username, String password) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "password");
        form.add("client_id", clientId);
        form.add("username", username);
        form.add("password", password);
        var answer = post(form, null, null);
        if (!answer.status().is2xxSuccessful()) {
            throw new IllegalStateException("Login failed with status " + answer.status().value());
        }
        return answer.accessToken();
    }

    /** RFC 8693 exchange, with the same parameters as the server (and the client authentication of the caller). */
    public Answer exchange(String subjectToken, String subjectTokenType, String audience, String clientId,
            String clientSecret) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
        form.add("requested_token_type", "urn:ietf:params:oauth:token-type:access_token");
        form.add("subject_token", subjectToken);
        form.add("subject_token_type", subjectTokenType);
        if (audience != null) {
            form.add("audience", audience);
        }
        return post(form, clientId, clientSecret);
    }

    @SuppressWarnings("unchecked")
    private Answer post(LinkedMultiValueMap<String, String> form, String clientId, String clientSecret) {
        return http.post()
            .uri(tokenEndpoint)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .accept(MediaType.APPLICATION_JSON)
            .headers(headers -> {
                if (clientId != null) {
                    headers.setBasicAuth(clientId, clientSecret);
                }
            })
            .body(form)
            .exchange((request, response) -> new Answer(response.getStatusCode(),
                    readJson(response.bodyTo(String.class))));
    }

    private static Map<String, Object> readJson(String body) {
        try {
            return tools.jackson.databind.json.JsonMapper.builder().build().readValue(body,
                    new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
        }
        catch (RuntimeException notJson) {
            return Map.of();
        }
    }

    public static SignedJWT parse(String token) {
        try {
            return SignedJWT.parse(token);
        }
        catch (ParseException failure) {
            throw new IllegalArgumentException("Not a JWT", failure);
        }
    }

    public static JWTClaimsSet claims(String token) {
        try {
            return parse(token).getJWTClaimsSet();
        }
        catch (ParseException failure) {
            throw new IllegalArgumentException("Not a JWT", failure);
        }
    }
}
