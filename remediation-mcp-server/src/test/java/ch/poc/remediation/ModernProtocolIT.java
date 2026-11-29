package ch.poc.remediation;

import ch.poc.remediation.support.AbstractToolFlowIT;
import ch.poc.remediation.support.IntegrationTest;
import ch.poc.remediation.support.McpTestClient;
import ch.poc.remediation.support.WireCapture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

@IntegrationTest
@Import(WireCapture.class)
class ModernProtocolIT extends AbstractToolFlowIT {

    @Test
    void explore() throws Exception {
        WireCapture.clear();
        try (var client = McpTestClient.connect(port, operatorToken())) {
            client.modernSdk().discover();
            client.listTools();
            client.call("restart_service", Map.of("service", "shop-api"));
            client.call("get_service_status", Map.of("service", "shop-api"));
        }
        Files.writeString(Path.of("target/modern-wire.txt"), String.join("\n-----\n", WireCapture.exchanges()));
    }
}
