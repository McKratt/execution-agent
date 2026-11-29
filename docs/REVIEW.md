# Integration review

Independent review and integration of the three implementers' work (contract `docs/CONTRACT.md`),
done on 2026-11-28 by a reviewer who wrote none of the original code.

> **Nothing in this repository has been built with Maven or run.** Maven Central was blocked
> (proxy 403) and only JDK 21 was installed, so `./mvnw verify` could not run. What was done
> instead is described in [How the code was checked](#how-the-code-was-checked). Treat every
> statement below about runtime behaviour as reasoning from the source code of the libraries, not
> as an observed result.

## How the code was checked

1. **Combined compilation.** All main and test sources (67 files after the review) were compiled
   together with `javac --release 21 -Xlint:all -parameters` against a tree of hand-written API
   stubs (Spring Framework/Boot, Spring AI, AWS SDK v2, Micrometer, SLF4J, Jakarta Validation and
   Mail, JUnit, Mockito, AssertJ, WireMock, GreenMail). The pass **succeeds with no error** (one
   harmless `[varargs]` lint warning in `BedrockIncidentInvestigatorTest`). `--release 21` also
   shows that no Java 22+ language feature or API is used; the build itself targets Java 25.
2. **Stubs checked against real sources.** Every stub signature that the production code relies
   on was compared with the source code of the exact releases, from shallow Git checkouts:
   Spring Framework `v7.1.0` (`RestClient`, `ExchangeFunction`, `ExecutorConfigurationSupport`),
   Spring Boot `v4.2.0` (`ClientHttpRequestFactoryBuilder`, `JdkClientHttpRequestFactoryBuilder`,
   `HttpClientSettings`, `HttpRedirects` mapping, `TaskSchedulingProperties`,
   `LifecycleProperties`, `ValueObjectBinder` default values, `spring.http.clients.*`,
   `spring.test.metrics.export`), Spring AI `v2.1.0` (`ChatClient`, `DefaultChatClient#entity`,
   `ChatModelCallAdvisor`, `DefaultChatClientUtils`, `ToolCallingProperties`,
   `ToolCallLimitBehavior`, `BedrockConverseProxyChatAutoConfiguration`,
   `BedrockAwsConnectionConfiguration`, `BedrockProxyChatModel.Builder`, message/metadata
   classes, `@Tool`/`@ToolParam`, `MethodToolCallback`), AWS SDK `2.55.14` (`ApacheHttpClient`,
   `ClientOverrideConfiguration`, `ExecutionInterceptor`, `SdkClientException`), WireMock Spring
   Boot `4.4.3` (annotations, default server). The test-library stubs (AssertJ, Mockito, JUnit,
   GreenMail, Jakarta Mail) are deliberately permissive: they prove that the test code is
   coherent with the production code, not that every assertion method exists exactly as written.
3. **Runtime harness.** The domain changes and the AI tools/prompt renderer (plain Java, no
   Spring runtime needed) were executed on JDK 21 with small `main`-based harnesses: path
   allowlist with `//`, transport-error type/detail split, the hourly investigation cap over a
   simulated clock, outgoing e-mail screening (blocked, unavailable, `null` verdict, no retry),
   wrapping and screening of transport error details. All checks passed. The JUnit tests
   themselves were not run.

## What was checked

| Area | Result |
|---|---|
| Cross-implementer compile coherence (signatures, bean types, package-private visibility, records, generics) | No defect in the original code: it compiled as delivered once the stubs existed |
| Bean uniqueness | One bean each of `Clock` (`monitoringClock`), `RestClient.Builder` (Boot), `ChatClient` (`incidentChatClient`), `BedrockRuntimeClient` (`bedrockRuntimeClient`), `ContentScreener`, `EndUserNotifier`, `TargetHttpClient`, `TargetProbe`, `IncidentInvestigator`, `IncidentReportPublisher`, `MonitoringCycle`; `AwsCredentialsProvider`/`AwsRegionProvider`/`BedrockAwsConnectionProperties` come from Spring AI's `BedrockAwsConnectionConfiguration` (imported by the Converse auto-configuration). The Titan/Cohere embedding auto-configurations are inactive (classes absent) |
| Custom `BedrockRuntimeClient` picked up by Spring AI | Yes: `bedrockProxyChatModel(..., ObjectProvider<BedrockRuntimeClient>)` passes `getIfAvailable()` to the builder, which only builds its own client when none is given. The async client (streaming, unused) is still Spring AI's own, without guardrail |
| `@ConfigurationProperties` binding | Every key of `application.yaml`, `application-local.yaml`, `application-it.yaml` and the targets ConfigMap matches `MonitoringProperties`; every environment variable of the ConfigMap, Secret and Compose file exists in the YAML |
| ITs start without AWS | Static dummy credentials and region in `application-it.yaml`; building the SDK clients makes no network call; ITs that exercise the AI path replace `ChatModel` and `ContentScreener` with `@MockitoBean`. The `ChatClient` reads `chatModel.getOptions()` per request (`DefaultChatClientUtils`), so stubbing it in the test method works |
| Allowlist enforcement | Probe: only configured check paths; fetch tool: `MonitoredTarget.isPathAllowed` before any request; absolute URI built from the configured base URL with a scheme/authority check; redirects `DONT_FOLLOW` (JDK `Redirect.NEVER`); GET only, no caller headers |
| Credentials | Only in `TargetRestClients` (Basic interceptor), never in the domain, the prompt or logs; `Target.toString()` masks the password; error messages mask URL user-info |
| Recipients | Only `MonitoredTarget.recipientEmails()` from configuration; never in the prompt; never logged or returned |
| Polling interval | `@Scheduled(fixedDelayString = "${monitoring.poll-interval:PT5M}")`, `MONITORING_POLL_INTERVAL` in `application.yaml` and the ConfigMap, ISO-8601 or `30s`/`5m` |
| Guardrail on Converse | `ConverseGuardrailInterceptor` on the sync client; `guardrail_intervened` gives `ContentFilteredException` from `entity()` (checked in `DefaultChatClient`) and a `BLOCKED_BY_GUARDRAIL` report |
| Structured output | Prompt-based format instructions appended by concatenation (no template rendering of untrusted text); native structured output not enabled |
| Tests | Unit `*Test` (Surefire) and integration `*IT` (Failsafe); WireMock without `http2PlainDisabled`; no `@MockBean`; no test reaches AWS |

## Defects found and fixed

| # | Defect | Fix |
|---|---|---|
| 1 | **E-mails written by the model were not screened** (known issue a). Tool-call arguments are not evaluated by the Converse guardrail, so a prompt injection that evaded the input screening could produce a phishing e-mail. | New domain enum `ContentSource { UNTRUSTED_INPUT, MODEL_OUTPUT }`; `ContentScreener.screen(String, ContentSource)`; `BedrockGuardrailContentScreener` maps it to `GuardrailContentSource.INPUT`/`OUTPUT`, fails closed on a `null` source, and tags its counter with `source=input|output`. `EndUserNotificationTool` (now `(EndUserNotifier, ContentScreener)`) screens `subject + "\n\n" + body` as `MODEL_OUTPUT` before sending; blocked or unavailable: nothing is sent, a `REJECTED` outcome is recorded (no rephrase-and-retry), WARN log, refusal text returned to the model. Tests: 4 new in `EndUserNotificationToolTest`, 1 in `BedrockIncidentInvestigatorTest`, 3 in `BedrockGuardrailContentScreenerTest`, plus a verification in `AgentInvestigationIT`. |
| 2 | **No graceful shutdown of a running cycle** (known issue b): the scheduler was interrupted immediately on SIGTERM. | `spring.task.scheduling.shutdown.await-termination: true`, `await-termination-period: 25s`, `spring.lifecycle.timeout-per-shutdown-phase: 5s` (property names verified in Boot 4.2 `TaskSchedulingProperties.Shutdown` and `LifecycleProperties`; Boot maps them to `setWaitForTasksToCompleteOnShutdown`/`setAwaitTerminationMillis`, which Spring 7.1 applies in the executor's destroy step, after the lifecycle stop). `terminationGracePeriodSeconds` raised from 30 to 35 to exceed 5 + 25 s. |
| 3 | **No global cost bound** (known issue c): a flapping target, or many failing targets, could trigger an unbounded number of investigations. | `monitoring.max-investigations-per-hour` (default 20, `MONITORING_MAX_INVESTIGATIONS_PER_HOUR`, `@Positive`) passed to `MonitoringCycleService`, which keeps a rolling one-hour window of investigation start times. Above the cap: one `NOT_INVESTIGATED` report per fingerprint (no LLM call), WARN log, investigated in a later cycle when the window has room. 4 new unit tests; documented in README, ARCHITECTURE, CONTRACT, ConfigMap. |
| 4 | **Logging rule contradicted by the code** (known issue d): contract 0.1.11 said "never log model answers" but the report line and the dry-run line log model text. | Decision: keep both (an operator cannot use the POC otherwise) — capped, single-line report fields (500 chars) and the dry-run subject (control characters removed, 150 chars, never the body or addresses). Contract 0.1.11, README security model, Known limitations and ARCHITECTURE (D15) now state this explicitly. |
| 5 | **`//` only refused at the start of a path** (known issue e), although the contract says no `//`. | `isPathAllowed` refuses `//` anywhere; check paths are validated the same way. New test `should_refuse_path_when_it_contains_a_double_slash_anywhere`. |
| 6 | **Transport error text reached the prompt unscreened** (known issue f): `ProbeResult.transportError` (exception messages, which can echo bytes sent by the target, e.g. "Invalid status line: ...") was put in the UNREACHABLE finding description and in the probe-results line. | `ProbeResult.transportErrorType()` (leading exception name, trusted) and `transportErrorDetail()` (rest, untrusted). `AnomalyDetector` writes only the type in the description. `AnomalyPromptRenderer` shows the type as text and the detail stripped of control characters, cut to 300 chars, screened (`UNTRUSTED_INPUT`) and wrapped in `<untrusted-data>` (else "transport error detail withheld by content screening"). Tests in `AnomalyDetectorTest` and `AnomalyPromptRendererTest`. |
| 7 | **Mockito self-attaches its agent at runtime** (known issue g), which JDK 21+ warns about and a future JDK will refuse. | `maven-dependency-plugin` `properties` goal + `<argLine>@{argLine} -javaagent:${org.mockito:mockito-core:jar}</argLine>` on Surefire **and** Failsafe, exactly as in the Mockito 5.24.0 Javadoc (section 0.3, checked); an empty `<argLine/>` property makes `@{argLine}` always resolvable. |
| 8 | **Health status copied unscreened into the prompt**: the first `"status": "[A-Z_]+"` value of a target's body went verbatim (up to 32 chars, e.g. `IGNORE_PREVIOUS_INSTRUCTIONS`) into the HEALTH_NOT_UP description, a plain-text part of the prompt. | Only `UP`, `DOWN`, `OUT_OF_SERVICE`, `UNKNOWN` are written; any other value becomes "a non-standard value" (the raw body is still available to the model, screened and wrapped). New test. |
| 9 | **Log injection through Unicode format characters**: the report line flattening removed control and line-separator characters but not `\p{Cf}` (bidi overrides, zero-width), unlike the mail adapter. | `LoggingIncidentReportPublisher.flatten` also removes `\p{Cf}`. |
| 10 | Test name not following `should_..._when_...` (`AnomalyPromptRendererTest.should_list_target_allowed_paths_findings_and_probe_results`). | Renamed `..._when_rendering`. |
| 11 | README documented a `monitoring_investigation_duration_seconds` timer that does not exist, and the guardrail metric without its new tag. | Observability section corrected. |
| 12 | `software.amazon.awssdk:apache-client` used directly (`GuardrailAdapterConfiguration`) but only available transitively. | Declared in `pom.xml` (version from the AWS BOM). |
| 13 | Docs out of date after the fixes (contract signatures, README status, limitations, threat model, sequence diagram). | `CONTRACT.md` amended in place (with a note at the top), README and ARCHITECTURE updated. |

## What remains unverified

- **No Maven build, no test run, no application start.** In particular unverified: dependency
  resolution of Boot 4.2.0 / Spring AI 2.1.0 / AWS BOM 2.55.14 / wiremock-spring-boot 4.4.3 /
  greenmail-junit5 2.1.15; GreenMail's JUnit 5 extension under JUnit Jupiter 6; WireMock with
  the Jetty version managed by Boot 4.2; the Mockito agent line; the Spring context start-up
  (validation, `@DefaultValue("")`, `users-emails: ""` binding to an empty list).
- **Spring AI runtime behaviour** with the scripted/mocked `ChatModel` (tool loop, tool context,
  Jackson 3 conversion of `InvestigationResponse`) is reasoned from the 2.1.0 sources, not
  observed.
- **AWS SDK model classes** (`ApplyGuardrailRequest`, `GuardrailContentSource.OUTPUT`,
  `ConverseRequest.guardrailConfig`...) are generated at build time; their names come from the
  2.55.14 service model and SDK conventions, not from a compiled jar.
- **Guardrail semantics:** which policies apply to `ApplyGuardrail` with `source = OUTPUT`;
  whether the prompt-attack filter evaluates Converse user messages without `guardContent`
  tags; behaviour with cross-Region inference profiles; IAM actions.
- **Shutdown ordering:** that the auto-configured task scheduler is destroyed (and waits) before
  the `bedrockRuntimeClient` bean is closed. If not, an investigation running at shutdown ends
  as `FAILED` instead of completing.
- **Container and Kubernetes:** the Dockerfile was not built and the manifests were not applied.

## First run checklist

Run these in order on a machine with JDK 25, Docker and access to Maven Central.

1. `./mvnw -B verify`
   - Dependency resolution fails: check the versions in `pom.xml` against Maven Central.
   - `Could not find or load main class @{argLine}` or `-javaagent` errors: the
     `maven-dependency-plugin` `properties` execution did not run (it binds to `initialize`), or
     the property name differs; temporarily remove the two `<argLine>` lines to isolate it.
   - A Spring context fails to start in an IT: read the first "APPLICATION FAILED TO START"
     block. Likely suspects: property binding/validation of `MonitoringProperties`, a missing
     placeholder (`wiremock.server.baseUrl` needs `@EnableWireMock` on the test class), or two
     beans of one type.
   - `AgentInvestigationIT` fails: check the number of `chatModel.call` invocations (3 expected)
     and the tool names in the prompts; the `ChatModel` mock must return `BedrockChatOptions`
     (a `ToolCallingChatOptions`) from `getOptions()`.
   - GreenMail or WireMock fail to start: look for a JUnit 6 / Jetty version conflict in
     `./mvnw dependency:tree`.
2. `./mvnw -B test` alone should be green before looking at ITs (unit tests need no Spring
   context).
3. `docker compose up -d`, then
   `AWS_PROFILE=... AWS_REGION=eu-central-2 BEDROCK_GUARDRAIL_ID=... BEDROCK_GUARDRAIL_VERSION=1 SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run`
   - Expect, ~5 s after start-up, "anomaly detected ... starting investigation" and an
     "Incident report:" line; e-mails (if any) at http://localhost:8025.
   - `AccessDeniedException` in the logs: IAM (`bedrock:InvokeModel`, `bedrock:ApplyGuardrail`)
     or model access in the Region.
   - `monitoring_guardrail_screenings_total{verdict="unavailable"}` rising on
     http://localhost:8080/actuator/prometheus: ApplyGuardrail calls fail (guardrail id/version,
     Region, IAM); content is withheld and e-mails are not sent (fail closed).
   - Check that the `/api/status` prompt-injection sample is withheld (`verdict="blocked"`,
     `source="input"`) if the model fetches it.
4. `docker build -t agent-monitoring:dev .` then `kubectl apply -k k8s/ --dry-run=server` on a
   test cluster before a real deployment.
