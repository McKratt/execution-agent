package ch.poc.remediation.support;

import dasniko.testcontainers.keycloak.KeycloakContainer;

/**
 * The one Keycloak of the test JVM, started on first use with the realm of the local setup
 * ({@code local/keycloak/realm/remediation-realm.json}, copied to the test classpath by the pom).
 * The image comes from the system property {@code keycloak.image} (default {@code quay.io/keycloak/keycloak:26.8.2};
 * {@code docker.io/keycloak/keycloak:26.8.2} is the fallback seen on Docker Hub).
 */
public final class KeycloakContainers {

    public static final String REALM = "remediation";

    /** Test value only. The realm file holds the placeholder {@code ${MCP_CLIENT_SECRET}}, replaced at import. */
    public static final String CLIENT_SECRET = "test-only-client-secret-not-real";

    private static final String DEFAULT_IMAGE = "quay.io/keycloak/keycloak:26.8.2";

    private static KeycloakContainer shared;

    private KeycloakContainers() {
    }

    /** The image of the system property {@code keycloak.image}; blank (an unset CI variable) means the default. */
    static String image() {
        var configured = System.getProperty("keycloak.image");
        return configured == null || configured.isBlank() ? DEFAULT_IMAGE : configured.strip();
    }

    public static synchronized KeycloakContainer shared() {
        if (shared == null) {
            var container = new KeycloakContainer(image())
                .withRealmImportFile("/keycloak/remediation-realm.json")
                .withEnv("MCP_CLIENT_SECRET", CLIENT_SECRET);
            container.start();
            shared = container;
        }
        return shared;
    }
}
