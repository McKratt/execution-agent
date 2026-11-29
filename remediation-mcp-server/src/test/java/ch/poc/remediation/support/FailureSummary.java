package ch.poc.remediation.support;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.boot.test.system.CapturedOutput;

/**
 * A short text for {@code assertThat(...).as(() -> ...)}: what an assertion on a tool's outcome needs to be readable
 * in a CI log, without any token. It holds the outcome, the last audit and failure lines of the server (identifiers,
 * closed reasons and HTTP statuses only) and the method and path of the requests that the fake third party received.
 */
public final class FailureSummary {

    private static final Pattern A_JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{10,}(\\.[A-Za-z0-9_-]*)*");

    private FailureSummary() {
    }

    public static String of(McpTestClient.Reply reply, CapturedOutput output, WireMockServer target) {
        var lines = output.getAll().lines()
            .filter(line -> line.contains("audit at=") || line.contains("Token exchange failed")
                    || line.contains("Call to the target service failed") || line.contains("No authenticated JWT")
                    || line.contains("is not the caller's"))
            .toList();
        var tail = lines.subList(Math.max(0, lines.size() - 6), lines.size());
        var requests = target.findAll(WireMock.anyRequestedFor(WireMock.anyUrl())).stream()
            .map(request -> request.getMethod() + " " + request.getUrl())
            .collect(Collectors.joining(", ", "[", "]"));
        return "outcome=" + reply.outcome() + (reply.error() ? " (tool error)" : "") + "\nlast audit and failure lines:\n"
                + tail.stream().map(FailureSummary::clean).collect(Collectors.joining("\n")) + "\nrequests received by the fake third party: "
                + requests;
    }

    private static String clean(String line) {
        var cut = line.length() > 320 ? line.substring(0, 320) : line;
        return "  " + A_JWT.matcher(cut).replaceAll("<jwt>");
    }
}
