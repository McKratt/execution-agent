package ch.poc.remediation.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.DockerClientFactory;

/**
 * Condition of the tests that need a real Keycloak in a container.
 * <ul>
 * <li>Docker is available: the tests run.</li>
 * <li>Docker is not available and {@code -Drequire.docker=true} is not set (a laptop, the sandbox): the tests are
 * skipped, with an explicit reason in the report.</li>
 * <li>Docker is not available and {@code -Drequire.docker=true} is set (the CI): the tests FAIL, so that a green
 * build can never mean "the Keycloak tests were skipped".</li>
 * </ul>
 */
public final class KeycloakAvailability implements ExecutionCondition {

    public static final String REQUIRE_DOCKER = "require.docker";

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (dockerIsAvailable()) {
            return ConditionEvaluationResult.enabled("Docker is available");
        }
        var message = "No Docker daemon is available: the tests against a real Keycloak cannot run.";
        if (Boolean.getBoolean(REQUIRE_DOCKER)) {
            throw new IllegalStateException(message + " They are REQUIRED (-D" + REQUIRE_DOCKER + "=true).");
        }
        return ConditionEvaluationResult
            .disabled(message + " SKIPPED; run with -D" + REQUIRE_DOCKER + "=true to make this a failure.");
    }

    private static boolean dockerIsAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        }
        catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }
}
