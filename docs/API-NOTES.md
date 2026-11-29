# API notes (verified 2026-11-28)

This file records the facts the implementation relies on, with their sources. Nothing was
compiled or run: Maven Central is not reachable from the build shell and only JDK 21 is
installed. Facts come from the **source code at the release tags** (shallow git checkouts of the
GitHub repositories), from **Maven Central metadata** (read with a web fetch), and from the
official documentation.

Legend: **[verified]** read in the source code or the official metadata/documentation.
**[unverified]** not checked, or only inferred: check before relying on it.

---

## 1. Versions

| Item | Version | Status | Source |
|---|---|---|---|
| Spring Boot | **4.2.0** (GA) | [verified] Maven Central `release` = 4.2.0 (versions 4.2.0-M1, M2, RC1, RC2, 4.2.0); git tag `v4.2.0`, commit "Release 4.2.0" dated 2026-11-15; reference docs at `/spring-boot/4.2/` show 4.2.0 | https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-starter-parent/maven-metadata.xml , https://github.com/spring-projects/spring-boot/tree/v4.2.0 , https://docs.spring.io/spring-boot/4.2/system-requirements.html |
| Spring Boot 4.2 announcement on spring.io/blog | not seen | [unverified] The blog front page (2026-11-28) lists 4.0.10 and 4.1.3 (2026-11-20) but no "4.2.0 available now" post. The artifacts are published anyway. | https://spring.io/blog |
| Spring Framework | 7.1.0 | [verified] `springFrameworkVersion=7.1.0` in Boot's `gradle.properties` at v4.2.0; system requirements: "Spring Framework 7.1.0 or above" | https://github.com/spring-projects/spring-boot/blob/v4.2.0/gradle.properties |
| Java 25 with Boot 4.2 | supported | [verified] "Spring Boot 4.2.0 requires at least Java 17 and is compatible with versions up to and including Java 27." | https://docs.spring.io/spring-boot/4.2/system-requirements.html |
| Spring AI | **2.1.0** (GA) | [verified] Maven Central `release` = 2.1.0 (also 2.0.3); git tag `v2.1.0`; blog post "Spring AI 2.1.0 GA and 2.0.3 GA Available Now", Nov 20, 2026 (post body could not be fetched) | https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml , https://spring.io/blog |
| Spring AI Boot baseline | Spring Boot 4.2.0 | [verified] `<spring-boot.version>4.2.0</spring-boot.version>` in the Spring AI root `pom.xml` at v2.1.0 | https://github.com/spring-projects/spring-ai/blob/v2.1.0/pom.xml |
| AWS SDK for Java v2 (bedrockruntime) used by Spring AI 2.1.0 | 2.55.14 | [verified] `<awssdk.version>` / `<bedrockruntime.version>` = 2.55.14 in the Spring AI root pom. Latest AWS SDK on Central is 2.59.11: the POM imports the AWS BOM **2.55.14** to stay aligned with Spring AI. | same pom ; https://repo1.maven.org/maven2/software/amazon/awssdk/bom/maven-metadata.xml |
| Maven | **3.10.2** | [verified] "Apache Maven 3.10.2 is the latest release. It is the recommended version for all users." 3.9.16 is the previous stable line; 4.0.0-rc-7 is a preview. Boot 4.2 itself builds with `mavenVersion=3.10.0`. | https://maven.apache.org/download.cgi , https://repo1.maven.org/maven2/org/apache/maven/apache-maven/maven-metadata.xml |
| Maven Wrapper | **3.3.4** | [verified] latest `maven-wrapper-distribution` on Central; `mvnw`/`mvnw.cmd` copied from tag `maven-wrapper-3.3.4`, files `maven-wrapper-distribution/src/resources/only-mvnw(.cmd)`, with the `@@project.version@@` token replaced by `3.3.4` (the only filtered token) | https://repo1.maven.org/maven2/org/apache/maven/wrapper/maven-wrapper-distribution/maven-metadata.xml , https://github.com/apache/maven-wrapper/tree/maven-wrapper-3.3.4/maven-wrapper-distribution/src/resources |
| WireMock Spring Boot | **4.4.3** | [verified] latest on Central (2026-10-05). Built against `spring-boot-test:4.0.3` / `spring-test:7.0.5` (compileOnly), `org.wiremock:wiremock-jetty12:3.13.2`, Jetty 12.1.6. Boot 4.2 manages Jetty **12.1.15**, which overrides the Jetty version (same 12.1 line). Compatibility with Boot 4.2 is expected but not tested. The WireMock doc page still shows version 4.0.9. | https://repo1.maven.org/maven2/org/wiremock/integrations/wiremock-spring-boot/maven-metadata.xml , https://github.com/wiremock/wiremock-spring-boot/blob/4.4.3/build.gradle , https://wiremock.org/docs/spring-boot/ |
| GreenMail (greenmail-junit5) | **2.1.15** | [verified] latest on Central; GreenMail 2.1.x = "Jakarta Mail 2.1.x, Angus Mail, Jakarta EE 10, Java 11". 2.1.15 uses jakarta.mail-api 2.1.5 + Angus 2.0.5, which are exactly the versions Boot 4.2 manages (`Jakarta Mail 2.1.5`, `Angus Mail 2.0.5`). It is built with JUnit 5.13.4; Boot 4.2 manages JUnit Jupiter **6.1.3**. The JUnit 6 extension API is expected to be compatible [unverified]. | https://repo1.maven.org/maven2/com/icegreen/greenmail-junit5/maven-metadata.xml , https://repo1.maven.org/maven2/com/icegreen/greenmail-parent/2.1.15/greenmail-parent-2.1.15.pom , https://greenmail-mail-test.github.io/greenmail/ |
| Docker base image | `eclipse-temurin:25-jre` / `25-jdk` (also `-noble`, `-alpine`) | [verified] tags present on Docker Hub (updated 2026-09) | https://hub.docker.com/v2/repositories/library/eclipse-temurin/tags?name=25-j |

Other versions managed by Boot 4.2.0 (from `platform/spring-boot-dependencies/build.gradle` and
`gradle.properties` at v4.2.0) [verified]: Jackson 3.1.8 (and Jackson 2 2.21.8), Micrometer
1.18.0, Prometheus client 1.10.0, Tomcat 11.0.27, Mockito 5.24.0, AssertJ 3.27.7, Awaitility
4.3.0, Maven Compiler Plugin 3.16.0, Failsafe 3.6.1, Lombok 1.18.48.

## 2. Spring Boot 4.2 starters and properties

Starters present in `starter/` at v4.2.0 [verified]
(https://github.com/spring-projects/spring-boot/tree/v4.2.0/starter):

- `spring-boot-starter-webmvc` (Tomcat). `spring-boot-starter-web` still exists but its
  description says "(deprecated in favor of spring-boot-starter-webmvc)".
- `spring-boot-starter-restclient` = `spring-boot-starter` + `spring-boot-starter-jackson` +
  `module:spring-boot-restclient` (auto-configured `RestClient.Builder`, prototype scope).
- `spring-boot-starter-mail` = `spring-boot-starter` + `module:spring-boot-mail`
  (`MailSenderAutoConfiguration`, `MailProperties` with prefix `spring.mail`, `MailHealthIndicator`).
- `spring-boot-starter-actuator` (includes `spring-boot-starter-micrometer-metrics`, `spring-boot-health`).
- `spring-boot-starter-validation`, `spring-boot-starter-test`.
- Test starters per module exist too: `spring-boot-starter-webmvc-test`,
  `spring-boot-starter-restclient-test`, `spring-boot-starter-mail-test` (= mail + test) ...

HTTP clients (module `spring-boot-http-client`) [verified]:

- `spring.http.clients.imperative.factory` = `http-components | jetty | reactor | jdk | simple`
  (`ImperativeHttpClientsProperties`). Without it Boot auto-detects the library on the
  classpath. WireMock brings Jetty (and jetty-client through jetty-proxy) on the **test**
  classpath, so the POC sets `jdk` explicitly.
- `spring.http.clients.connect-timeout`, `spring.http.clients.read-timeout`,
  `spring.http.clients.redirects` (`HttpClientsProperties extends HttpClientSettingsProperties`).
- Programmatic: `org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder.jdk()`
  returns `JdkClientHttpRequestFactoryBuilder` (`withHttpClientCustomizer(Consumer<HttpClient.Builder>)`,
  `build(HttpClientSettings)`); `org.springframework.boot.http.client.HttpClientSettings` is a record
  with `defaults()`, `withTimeouts(Duration, Duration)`, `withConnectTimeout`, `withReadTimeout`,
  `withRedirects(HttpRedirects)`, `withInetAddressFilter(...)`; `HttpRedirects` =
  `FOLLOW_WHEN_POSSIBLE | FOLLOW | DONT_FOLLOW`.
  Source: https://github.com/spring-projects/spring-boot/tree/v4.2.0/module/spring-boot-http-client/src/main/java/org/springframework/boot/http/client
- Boot does not set the HTTP version of the JDK client [verified: no version handling in
  `JdkClientHttpRequestFactoryBuilder`/`JdkHttpClientBuilder`], so the JDK default (HTTP/2 with
  h2c upgrade on `http://`) applies. To avoid h2c upgrade issues with plain-HTTP servers
  (including WireMock) without any WireMock-specific setting, the adapters force HTTP/1.1 with
  `withHttpClientCustomizer(b -> b.version(HttpClient.Version.HTTP_1_1))`.

Spring Framework 7.1 `RestClient` [verified, `spring-web/.../RestClient.java` at v7.1.0]:
`Builder.baseUrl(String|URI)`, `defaultHeaders(Consumer<HttpHeaders>)`,
`requestInterceptor(ClientHttpRequestInterceptor)`, `requestFactory(ClientHttpRequestFactory)`,
`clone()`; `RequestHeadersSpec.exchange(ExchangeFunction<T>)` and
`exchangeForRequiredValue(RequiredValueExchangeFunction<T>)`.
`org.springframework.http.client.support.BasicAuthenticationInterceptor` still exists.
`HttpHeaders.setBasicAuth(String, String)` is the alternative.

Scheduling [verified, `Scheduled.java` / `ScheduledAnnotationBeanPostProcessor.java` at v7.1.0]:
`fixedDelayString` / `initialDelayString` accept "a plain integer", or any
`DurationFormat.Style`: "the ISO8601 style or the SIMPLE style" (parsed by
`DurationFormatterUtils.detectAndParse`). So `@Scheduled(fixedDelayString = "${monitoring.poll-interval}",
initialDelayString = "${monitoring.initial-delay}")` works with `PT5M`, `PT30S` and also `5m`, `30s`.
Javadoc note: "With virtual threads, fixed rates and cron triggers are recommended over fixed
delays." (virtual threads are not enabled in this POC).

Other Boot facts [verified]:
- `@ConditionalOnBooleanProperty` exists (`org.springframework.boot.autoconfigure.condition`).
- `org.springframework.boot.context.properties.bind.DefaultValue` and `@ConfigurationPropertiesScan` exist.
- Health probes: `AvailabilityProbesAutoConfiguration` is
  `@ConditionalOnBooleanProperty(name = "management.endpoint.health.probes.enabled", matchIfMissing = true)`:
  liveness/readiness groups are on by default in 4.2.
- `management.observations.*` (`ObservationProperties`), `management.prometheus.metrics.export.*`.
- The Boot parent sets `maven.compiler.release` from `java.version`, compiles with `-parameters`,
  and configures failsafe executions `integration-test` + `verify` in plugin management.
- Mockito bean overriding: `@MockitoBean` (`org.springframework.test.context.bean.override.mockito`,
  Spring Framework); `@MockBean` no longer exists in Boot 4.

## 3. Spring AI 2.1.0: Amazon Bedrock Converse

Source: https://github.com/spring-projects/spring-ai/tree/v2.1.0 (modules `models/spring-ai-bedrock-converse`,
`auto-configurations/models/spring-ai-autoconfigure-model-bedrock-ai`, `starters/spring-ai-starter-model-bedrock-converse`)
and the docs page `spring-ai-docs/.../api/chat/bedrock-converse.adoc` at the same tag.

- Starter: `org.springframework.ai:spring-ai-starter-model-bedrock-converse` [verified]. It brings
  `spring-ai-bedrock-converse`, `spring-ai-autoconfigure-model-bedrock-ai`, `spring-ai-client-chat`,
  `spring-ai-autoconfigure-model-chat-client`, `spring-ai-autoconfigure-model-chat-memory`.
  `spring-ai-bedrock-converse` depends (compile) on `software.amazon.awssdk:bedrockruntime`, `sts`
  (needed for IRSA web identity), `netty-nio-client`, `apache-client`.
- Chat model class: `org.springframework.ai.bedrock.converse.BedrockProxyChatModel`; options:
  `org.springframework.ai.bedrock.converse.BedrockChatOptions` (fields: model, frequencyPenalty,
  maxTokens, presencePenalty, requestParameters, stopSequences, temperature, topK, topP,
  toolCallbacks, toolContext, cacheOptions, outputSchema) [verified].
- Selection: `spring.ai.model.chat=bedrock-converse` (constant `SpringAIModels.BEDROCK_CONVERSE`;
  the auto-configuration matches when the property is missing) [verified].
- Connection properties, prefix `spring.ai.bedrock.aws` (`BedrockAwsConnectionProperties`) [verified]:
  `region` (default **`us-east-1`**, so set it explicitly), `access-key`, `secret-key`,
  `session-token`, `profile.name|credentials-path|configuration-path`, `timeout` (PT5M),
  `connection-timeout` (PT5S), `async-read-timeout` (PT30S), `connection-acquisition-timeout` (PT30S),
  `socket-timeout` (PT90S).
- Credentials (`BedrockAwsConnectionConfiguration`, `@ConditionalOnMissingBean AwsCredentialsProvider`)
  [verified]: access-key + secret-key -> `StaticCredentialsProvider`; else profile ->
  `ProfileCredentialsProvider`; else `DefaultCredentialsProvider.builder().build()` (env, system
  properties, web identity token = IRSA, container credentials = EKS Pod Identity, instance profile).
  Region: `StaticRegionProvider` when `region` has text, else `DefaultAwsRegionProviderChain`.
- Chat properties, prefix `spring.ai.bedrock.converse.chat` (`BedrockConverseProxyChatProperties`)
  [verified]: `model`, `temperature`, `max-tokens`, `top-p`, `top-k`, `stop-sequences`,
  `frequency-penalty`, `presence-penalty`, `request-parameters` (since 2.1.0, mapped to
  `additionalModelRequestFields`), `cache-options`. The old `spring.ai.bedrock.converse.chat.options.*`
  keys are deprecated since 2.0.0. Model has no default.
- Auto-configured `BedrockProxyChatModel` bean injects `ObjectProvider<BedrockRuntimeClient>` and
  `ObjectProvider<BedrockRuntimeAsyncClient>` and uses them **if a bean exists** (`getIfAvailable()`);
  otherwise it builds its own clients with the connection properties [verified]. Spring AI's
  `BedrockProxyChatModel.call()` uses the **sync** `BedrockRuntimeClient.converse(...)`; `stream()`
  uses the async client.
- `BedrockProxyChatModel.Builder.toolCallingManager(...)` is deprecated since 2.0.0: tool
  execution is done by `ToolCallingAdvisor` in `ChatClient` [verified].

### Bedrock Guardrails: NOT supported natively by Spring AI 2.1.0 [verified]

- `BedrockChatOptions` has no guardrail option; `BedrockProxyChatModel.createRequest(...)` builds
  `ConverseRequest.builder().modelId(..).inferenceConfig(..).messages(..).system(..)
  .additionalModelRequestFields(..).toolConfig(..).requestMetadata(..).outputConfig(..)` and never
  calls `guardrailConfig(...)`. A search for "guardrail" in the Bedrock Converse model and
  auto-configuration modules only finds the stop-reason mapping:
  `ConverseApiUtils.finishReasonCategory`: `GUARDRAIL_INTERVENED, CONTENT_FILTERED -> FinishReasonCategory.FILTERED`.
- What 2.1 does provide (provider-agnostic, `spring-ai-client-chat`) [verified]:
  - `org.springframework.ai.chat.client.ContentFilteredException` (since 2.1.0): thrown by
    `ChatClient...call().entity(...)` when the finish reason category is `FILTERED` (Bedrock
    `guardrail_intervened`) and the text is empty or cannot be converted. Carries
    `getFinishReason()` and `getText()`.
  - `org.springframework.ai.chat.client.GuardrailRefusalException extends ContentFilteredException`
    and `org.springframework.ai.chat.model.GuardrailRefusal` (finish reason `guardrailRefusal`): for
    **application-level** guardrails implemented as advisors, not for Bedrock Guardrails.
- **Workaround 1 (guardrail on every Converse call):** define a `BedrockRuntimeClient` bean whose
  `ClientOverrideConfiguration` has an AWS SDK `ExecutionInterceptor` that, in
  `modifyRequest(Context.ModifyRequest, ExecutionAttributes)`, replaces a `ConverseRequest` with
  `request.toBuilder().guardrailConfig(GuardrailConfiguration.builder().guardrailIdentifier(id)
  .guardrailVersion(version).trace(GuardrailTrace.DISABLED).build()).build()`. The auto-configured
  `BedrockProxyChatModel` picks the bean up. The AWS SDK interceptor API
  (`software.amazon.awssdk.core.interceptor.ExecutionInterceptor`, `ClientOverrideConfiguration.Builder.addExecutionInterceptor`)
  is long-standing AWS SDK v2 API [verified from SDK knowledge, not re-read in source for 2.55.14].
  When defining this bean, Spring AI's `spring.ai.bedrock.aws.*timeout` properties are no longer
  applied by Spring AI: the bean must apply them itself (inject `BedrockAwsConnectionProperties`).
- **Workaround 2 (mandatory for tool results):** call `ApplyGuardrail` with the AWS SDK v2 on each
  tool result before returning it to the model. This is required anyway, because **a Converse
  `guardrailConfig` does not evaluate tool results** (see section 5).

## 4. Spring AI 2.1.0: ChatClient, tools, structured output, observability

Source: `spring-ai-model`, `spring-ai-client-chat`, `auto-configurations/models/tool`,
`auto-configurations/models/chat/client`, `auto-configurations/models/chat/observation` at v2.1.0.

Tool calling [verified]:
- Annotations: `org.springframework.ai.tool.annotation.Tool` (`name`, `description`,
  `returnDirect`, `requiresConfirmation` (since 2.1.0), `resultConverter`) and
  `org.springframework.ai.tool.annotation.ToolParam` (`required`, `description`).
- Tool name defaults to the method name. Non-public classes/methods are supported (`setAccessible`).
- `ChatClient.ChatClientRequestSpec.tools(Object... tools)` (POJOs with `@Tool` methods,
  `ToolCallback`, `ToolCallbackProvider`, arrays, collections), `toolCallbacks(...)`,
  `toolContext(Map<String, Object>)`; `ChatClient.Builder.defaultTools(Object...)`,
  `defaultToolCallbacks(...)`, `defaultToolContext(Map)`.
- `org.springframework.ai.chat.model.ToolContext` (`getContext()`): a `ToolContext` method
  parameter is excluded from the JSON schema sent to the model; if a tool method declares one,
  a non-empty tool context is required, else `IllegalArgumentException`.
- `ChatClient` auto-registers a `ToolCallingAdvisor` (`org.springframework.ai.chat.client.advisor`;
  `ToolCallAdvisor` is deprecated) unless one is present or auto-registration is disabled.
- The auto-configured `ChatClient.Builder` (prototype bean, `ChatClientAutoConfiguration`) uses the
  auto-configured `ToolCallingManager` bean, which applies `spring.ai.tools.*`. A builder created
  with `ChatClient.builder(chatModel)` gets a default manager that **ignores** these properties:
  inject `ChatClient.Builder`.
- Tool call limits (`DefaultToolCallingManager`, since 2.0.1), properties prefix
  `spring.ai.tools.limits` (`ToolCallingProperties.Limits`):
  `max-calls-per-tool-default` (default `DefaultToolCallingManager.DEFAULT_MAX_CALLS_PER_TOOL` = 40),
  `max-calls-per-tool.<toolName>` (map; `-1` exempts), `excluded-tools`,
  `max-total-tool-calls` (default `DEFAULT_MAX_TOTAL_TOOL_CALLS` = 150; `-1` disables),
  `on-limit-exceeded` = `THROW` (default) | `RETURN_ERROR_RESPONSE`
  (`org.springframework.ai.model.tool.ToolCallLimitBehavior`). With `THROW` the manager throws
  `org.springframework.ai.model.tool.ToolCallLimitExceededException` (`getToolName()`,
  `getLimit()`, `getPartialToolExecutionResult()`). Limits count the tool calls of the current
  turn (from the last `UserMessage`). Builder API: `ToolCallingManager.builder()
  .maxCallsPerTool(int)`, `.maxCallsPerTool(String, int)`, `.maxTotalToolCalls(int)`,
  `.onLimitExceeded(ToolCallLimitBehavior)`.
- Other tool properties: `spring.ai.tools.throw-exception-on-error` (default `false`: tool
  exceptions become messages for the model), `spring.ai.tools.observations.include-content`
  (default `false`), `spring.ai.tools.resolution.fallback.*` (disabled by default: only the tools
  attached to a request can run).
- Tool-call confirmation (2.1.0): `@Tool(requiresConfirmation = true)`; policy
  `org.springframework.ai.model.tool.ToolCallConfirmationPolicy` (default `fromToolMetadata()`);
  `DefaultToolCallingManager` throws `ToolCallConfirmationRequiredException` and the
  `ToolCallingAdvisor` loop **pauses**: the reply goes back to the caller with the keys of the calls
  awaiting a decision (`ToolCallDecisions#awaitingDecision`); the application resumes with
  `ToolCallingManager.executeToolCalls(Prompt, ChatResponse, ToolCallDecisions)`. Properties:
  `spring.ai.tools.confirmation.enabled` (default `true`), `spring.ai.tools.confirmation.tools`
  (extra tool names needing confirmation). Blog: "Human in the Loop with Spring AI 2.1: Tool Calls
  That Survive a Restart" (Nov 24, 2026). **Not used by this POC** (the mail tool is not
  confirmation-gated; it is restricted by recipients allowlist, cooldown and dry-run).

Structured output [verified]:
- `ChatClient.CallResponseSpec`: `<T> @Nullable T entity(Class<T>)`,
  `entity(ParameterizedTypeReference<T>)`, `entity(StructuredOutputConverter<T>)`,
  `<T> ResponseEntity<ChatResponse, T> responseEntity(Class<T>)` (record `ResponseEntity(response, entity)`),
  `chatResponse()`, `content()`.
- `org.springframework.ai.converter.BeanOutputConverter` uses Jackson 3 (`tools.jackson.databind`)
  and generates the JSON schema with victools; descriptions come from `@JsonPropertyDescription`,
  `@JsonClassDescription` (Jackson annotations, `com.fasterxml.jackson.annotation`), `@ToolParam`
  or `@Schema`.
- Native structured output (optional): `.advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)`;
  Bedrock maps it to Converse `outputConfig` (`json_schema`). Model support varies: the POC uses
  the default prompt-based conversion [model support unverified].
- `entity(...)` throws `ContentFilteredException` on a `FILTERED` response that cannot be converted
  (see section 3).
- Template rendering: system/user text is rendered as a template **only when params are given**
  (`DefaultChatClientUtils`). Never concatenate untrusted text into a template that has params;
  pass it as a param value.

Observability properties and defaults [verified]:

| Property | Default |
|---|---|
| `spring.ai.chat.client.observations.log-prompt` | `false` |
| `spring.ai.chat.client.observations.log-completion` | `false` |
| `spring.ai.chat.observations.log-prompt` | `false` |
| `spring.ai.chat.observations.log-completion` | `false` |
| `spring.ai.chat.observations.include-error-logging` | `false` |
| `spring.ai.tools.observations.include-content` | `false` |
| `spring.ai.chat.client.tool-calling.enabled` (auto-registration of `ToolCallingAdvisor`) | `true` |

Testing utilities: `spring-ai-test` (in the BOM) only contains abstract base tests for Spring AI's
own modules (vector stores, tool-calling advisor ITs, options tests). There is no mock
`ChatModel`: tests implement `ChatModel` themselves or use `@MockitoBean ChatModel` [verified].

## 5. Amazon Bedrock Guardrails (Converse and ApplyGuardrail)

Converse `guardrailConfig` [verified]
(https://docs.aws.amazon.com/bedrock/latest/userguide/guardrails-use-converse-api.html):
- `GuardrailConfiguration`: `guardrailIdentifier`, `guardrailVersion`, `trace`
  (`enabled | disabled | enabled_full`); `streamProcessingMode` only for ConverseStream.
- "If you don't provide the `guardContent` field, the guardrail doesn't assess the system prompt message."
- With tools, **not evaluated**: tool results (`messages[].content[].toolResult`), tool definitions,
  and the tool call arguments generated by the model (`toolUse.input`). Evaluated: "Input prompts,
  system prompts, model responses" in `text`/`guardContent`.
- When the guardrail intervenes: "The `stopReason` field in the response is set to
  `guardrail_intervened`", and the output contains the blocked message configured in the guardrail.
- Prompt attack filter page: "The prompt attack filter does not evaluate tool results."
  (https://docs.aws.amazon.com/bedrock/latest/userguide/guardrails-prompt-attack.html). The page
  does not say whether ApplyGuardrail with `source=INPUT` applies the prompt-attack filter; it is
  an input filter (`inputStrength`, `inputAction`) so `INPUT` is the right source [inferred].

ApplyGuardrail [verified]
(https://docs.aws.amazon.com/bedrock/latest/APIReference/API_runtime_ApplyGuardrail.html, and the
AWS SDK v2 service model `services/bedrockruntime/src/main/resources/codegen-resources/service-2.json`
at tag `2.55.14`, https://github.com/aws/aws-sdk-java-v2/tree/2.55.14):
- `POST /guardrail/{guardrailIdentifier}/version/{guardrailVersion}/apply`
- Request `ApplyGuardrailRequest`: `guardrailIdentifier` (id or ARN, required), `guardrailVersion`
  (`[1-9][0-9]{0,7}` or `DRAFT`, required), `source` (`GuardrailContentSource`: `INPUT | OUTPUT`,
  required), `content` (list of `GuardrailContentBlock`, required; union of `text`
  (`GuardrailTextBlock`: `text` required, `qualifiers` list of `GuardrailContentQualifier`
  `grounding_source | query | guard_content`) or `image`), `outputScope`
  (`GuardrailOutputScope`: `INTERVENTIONS | FULL`).
- Response `ApplyGuardrailResponse`: `action` (`GuardrailAction`: `NONE | GUARDRAIL_INTERVENED`),
  `actionReason`, `outputs` (list of `GuardrailOutputContent` with `text`), `assessments` (list of
  `GuardrailAssessment`: `topicPolicy`, `contentPolicy` (filters with `type`, `confidence`,
  `action`, `detected`), `wordPolicy`, `sensitiveInformationPolicy`, ...), `usage`, `guardrailCoverage`.
- Errors: `AccessDeniedException` 403, `ResourceNotFoundException` 404, `ValidationException` 400,
  `ServiceQuotaExceededException` 400, `ThrottlingException` 429, `InternalServerException` 500,
  `ServiceUnavailableException` 503.
- AWS SDK v2 Java classes (package `software.amazon.awssdk.services.bedrockruntime` and
  `.model`): `BedrockRuntimeClient#applyGuardrail(ApplyGuardrailRequest)`, `ApplyGuardrailRequest`,
  `ApplyGuardrailResponse`, `GuardrailContentSource`, `GuardrailContentBlock`, `GuardrailTextBlock`,
  `GuardrailAction`, `GuardrailOutputContent`, `GuardrailConfiguration`, `GuardrailTrace`,
  `ConverseRequest` (has `guardrailConfig`), `StopReason.GUARDRAIL_INTERVENED`. Java enum constants
  follow the SDK naming (`GuardrailTrace.DISABLED`, `GuardrailContentSource.INPUT`,
  `GuardrailAction.GUARDRAIL_INTERVENED`) [class names verified from the service model; generated
  Java names follow the SDK code generator conventions].
- IAM: Converse needs `bedrock:InvokeModel` on the model / inference profile (and the foundation
  models of every destination Region of a cross-Region profile), and guardrail use needs
  `bedrock:ApplyGuardrail` on `arn:aws:bedrock:<region>:<account>:guardrail/<id>` [unverified:
  the IAM page could not be read; confirm with the Bedrock guardrails permissions documentation].

Region and model [partly verified]: from eu-central-2 (Zurich), EU cross-Region inference
profiles such as `eu.anthropic.claude-sonnet-4-5-20250929-v1:0` and
`eu.anthropic.claude-haiku-4-5-20251001-v1:0` are available; prompts may be processed in other EU
Regions (https://aws.amazon.com/blogs/alps/unlocking-ai-flexibility-in-switzerland-a-guide-to-cross-region-inference-for-eu-data-processing-and-model-access).
Guardrail behaviour with cross-Region inference was not checked [unverified]. The guardrail must
exist in the Region configured in `spring.ai.bedrock.aws.region` [unverified].

## 6. Test libraries

- WireMock Spring Boot 4.4.3 [verified in source, package `org.wiremock.spring`]: `@EnableWireMock`
  (takes `@ConfigureWireMock` entries), `@ConfigureWireMock` (`name` default `"wiremock"`, `port`
  default 0 = random, `baseUrlProperties` default `{"wiremock.server.baseUrl"}`, `portProperties`
  default `{"wiremock.server.port"}`, `filesUnderClasspath`, `resetWireMockServer` default `true`,
  `registerSpringBean` default `false`, ...), `@InjectWireMock("name")` to inject the
  `WireMockServer`. There is no `http2PlainDisabled` attribute in 4.4.3; none is needed because the
  adapters use HTTP/1.1 (section 2).
- GreenMail 2.1.15: `@RegisterExtension static GreenMailExtension greenMail = new
  GreenMailExtension(ServerSetupTest.SMTP)` (SMTP on localhost:3025),
  `GreenMailConfiguration.aConfig().withUser(...)`, `withPerMethodLifecycle(...)`;
  `greenMail.getReceivedMessages()` [verified on the GreenMail site; method names from the
  well-known API].

## 7. Container image

Boot 4.2 reference "Dockerfiles" page [verified]
(https://docs.spring.io/spring-boot/4.2/reference/packaging/container-images/dockerfiles.html):
extract with `java -Djarmode=tools -jar application.jar extract --layers --destination extracted`,
then copy `extracted/dependencies/`, `extracted/spring-boot-loader/`,
`extracted/snapshot-dependencies/`, `extracted/application/` into the runtime image and start with
`java -jar application.jar` ("AOT cache (and CDS) friendly"). The official example uses
`bellsoft/liberica-openjre-debian:25-cds`; the POC uses `eclipse-temurin:25-jre` as requested.

## 8. Points to re-check when the build can run

1. `./mvnw -q verify` resolves every dependency (Boot 4.2.0, Spring AI 2.1.0, AWS BOM 2.55.14,
   wiremock-spring-boot 4.4.3, greenmail-junit5 2.1.15).
2. GreenMail's JUnit 5 extension under JUnit Jupiter 6.1.3.
3. WireMock (Jetty 12.1.15 managed by Boot) starts in the Boot 4.2 test context.
4. IAM actions for Converse + guardrail + ApplyGuardrail in the target account.
5. Model availability in the chosen Region / inference profile, and whether it supports tool use.

## 9. Facts verified during the integration review (2026-11-28)

See `docs/REVIEW.md` for the review itself. Sources: the same release-tag checkouts.

- Graceful shutdown of `@Scheduled` tasks [verified, Boot `v4.2.0`
  `core/spring-boot-autoconfigure/.../task/TaskSchedulingProperties.java` and
  `TaskSchedulingConfigurations.java`; Framework `v7.1.0` `ExecutorConfigurationSupport.java`]:
  `spring.task.scheduling.shutdown.await-termination` (boolean) and
  `spring.task.scheduling.shutdown.await-termination-period` (`Duration`) are applied to the
  `ThreadPoolTaskSchedulerBuilder` (`awaitTermination`, `awaitTerminationPeriod`). With
  `waitForTasksToCompleteOnShutdown=true` the executor skips the early lifecycle stop and waits in
  its destroy step, after the lifecycle stop phases. `spring.lifecycle.timeout-per-shutdown-phase`
  (`LifecycleProperties`, default 30 s) bounds each lifecycle phase (web server drain).
- `HttpRedirects.DONT_FOLLOW` is mapped to `java.net.http.HttpClient.Redirect.NEVER`
  (`JdkHttpClientBuilder`) [verified].
- `HttpClientSettings` also has `withInetAddressFilter(InetAddressFilter)` in 4.2 (not used: the
  base URL comes from configuration only) [verified].
- `spring.test.metrics.export` is the Boot 4 property (`MetricsContextCustomizerFactory`,
  module `spring-boot-micrometer-metrics-test`); `spring.test.observability.auto-configure` is
  deprecated in its favour [verified].
- `BedrockProxyChatModel.Builder` builds its own `BedrockRuntimeClient` only when none was given
  (`if (this.bedrockRuntimeClient == null)`) [verified].
- `DefaultChatClient#entity` throws `ContentFilteredException` when the finish-reason category is
  `FILTERED` and the text is empty or cannot be converted; `GuardrailRefusalException` first for
  application-level refusals [verified]. Format instructions are appended to the last user
  message by plain concatenation (`ChatModelCallAdvisor#augmentWithFormatInstructions`); native
  structured output only when requested [verified]. The `ChatClient` reads
  `chatModel.getOptions()` per request (`DefaultChatClientUtils`) [verified].
- `spring.ai.tools.limits.on-limit-exceeded` values: `THROW`, `RETURN_ERROR_RESPONSE`
  (`ToolCallLimitBehavior`) [verified].
- `@DefaultValue` on a constructor-bound property: an empty `value()` creates an empty instance
  (collections, nested records); a non-empty value is converted (`ValueObjectBinder`) [verified].
- Mockito agent for JDK 21+: `maven-dependency-plugin` goal `properties` plus Surefire
  `<argLine>@{argLine} -javaagent:${org.mockito:mockito-core:jar}</argLine>` [verified: Mockito
  5.24.0 Javadoc, `Mockito` class, section 0.3].
- `ApplyGuardrail` `source = OUTPUT` exists (`GuardrailContentSource`: `INPUT | OUTPUT`, service
  model) [verified]; which guardrail policies apply to `OUTPUT` (output content filters,
  sensitive-information filters) [unverified: AWS documentation not re-read].

## 10. Remediation MCP server: versions and facts (verified 2026-11-29)

Used by section 8 of [`ARCHITECTURE.md`](ARCHITECTURE.md) and by the README section "Remediation MCP server".
Same legend as above, plus **[verified by run]**: executed in a research PoC (Boot 4.2.0, Spring AI 2.1.0, JDK 21,
not on the `remediation-mcp-server` module, not on JDK 25). Shallow checkouts of the release tags were used for the
source reads (keycloak `26.8.2`, spring-security `7.2.0`, spring-boot `v4.2.0`, spring-ai `v2.1.0`), and the
MCP specification was read in the `main` branch of the `modelcontextprotocol/modelcontextprotocol` repository
(`keycloak.org`, `quay.io`, `docs.spring.io`, `modelcontextprotocol.io`, the RFC sites and `docs.aws.amazon.com`
were not reachable from the authoring sandbox). No RFC was read at the source: what is said about RFC 8693, 8707
and 9728 comes from the MCP specification and the Keycloak and Spring documentation. The module's own tests were run afterwards: locally on JDK 25 (131 unit and 90 integration tests, 0 failures,
16 skipped for lack of Docker), and in GitHub Actions run 46263594900 (commit 1f1e94d, all jobs green; the history of runs is in 10.7), which
exercised a real Keycloak 26.8.2. Statements below say which source backs them.

### 10.1 Versions

| Item | Version | Status | Source |
|---|---|---|---|
| Keycloak | **26.8.2** (2026-11-05) | [verified] Maven Central `release` = 26.8.2; last semver tag; Docker Hub `latest` has the same digest as `26.8.2`. No LTS: only the latest minor version is supported | https://repo1.maven.org/maven2/org/keycloak/keycloak-core/maven-metadata.xml , `git ls-remote --tags https://github.com/keycloak/keycloak` , https://hub.docker.com/v2/repositories/keycloak/keycloak/tags , https://github.com/keycloak/keycloak/blob/26.8.2/RELEASES.md |
| Keycloak image `quay.io/keycloak/keycloak:26.8.2` (default of the `keycloak.image` property) | 26.8.2 | [verified by run] Docker Compose pulled it in the jobs `keycloak-realm-smoke` and `mcp-server-app-smoke` of run 46263594900 (log lines `Image quay.io/keycloak/keycloak:26.8.2 Pulling` and `Pulled`), and both passed on it. The job `mcp-server` of that run passed no override (`KEYCLOAK_IMAGE` empty), so Testcontainers used the same default; the Testcontainers log line `tc.quay.io/keycloak/keycloak:26.8.2` appears in the logs of run 46263139257. (From the authoring sandbox the tag could not be tested: quay.io answered HTTP 403.) | https://github.com/McKratt/execution-agent/actions/runs/46263594900 ; `RELEASES.md` and `docs/guides/server/containers.adoc` at tag 26.8.2 |
| Keycloak image `docker.io/keycloak/keycloak:26.8.2` (fallback) | 26.8.2 | [verified] the tag exists on Docker Hub. [unverified] that it was ever pulled or run by this project (CI used quay.io), and that Docker Hub is an official mirror | https://hub.docker.com/v2/repositories/keycloak/keycloak/tags |
| Spring Boot | 4.2.0 | [verified] see section 1. Manages Spring Security **7.2.0**, Spring Framework 7.1.0, Testcontainers 2.0.5, JUnit Jupiter 6.1.3, Jackson 3.1.8 | https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom |
| Spring Security | **7.2.0** (managed by Boot 4.2.0) | [verified] `<spring-security.version>7.2.0</spring-security.version>`; source read at tag 7.2.0 (commit 00d5006) | same BOM ; https://github.com/spring-projects/spring-security/tree/7.2.0 |
| Spring AI | **2.1.0** | [verified] see section 1 (Central `release` = 2.1.0, 2026-11-19) | https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml |
| MCP Java SDK (`io.modelcontextprotocol.sdk:mcp`, `mcp-core`, `mcp-json-jackson3`) | **2.2.0** (2026-11-13) | [verified] Central `release` = 2.2.0; `<mcp.sdk.version>2.2.0</mcp.sdk.version>` in the Spring AI root `pom.xml` at v2.1.0; [verified by run] resolved by `dependency:tree` | https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp/maven-metadata.xml , https://github.com/spring-projects/spring-ai/blob/v2.1.0/pom.xml |
| MCP specification | **2026-07-28** ("latest" in the docs navigation; 2025-11-25 is the previous one) | [verified] Its publication date: [unverified] (the version name is the date of the last breaking change) | `docs/docs.json` and `docs/docs/2026-07-28/learn/versioning.mdx` in https://github.com/modelcontextprotocol/modelcontextprotocol |
| `com.github.dasniko:testcontainers-keycloak` | **4.4.1** (2026-11-21) | [verified] Central `release`; its 4.4.1 POM depends on Testcontainers 2.0.5 and is tested with `keycloak.version` 26.8.2; README badge "Keycloak-26.8". Spring Boot does not manage it | https://repo1.maven.org/maven2/com/github/dasniko/testcontainers-keycloak/maven-metadata.xml , https://repo1.maven.org/maven2/com/github/dasniko/testcontainers-keycloak/4.4.1/testcontainers-keycloak-4.4.1.pom |
| Testcontainers | **2.0.5** (managed by Boot 4.2.0) | [verified] Use `org.testcontainers:testcontainers-junit-jupiter`: the old name `org.testcontainers:junit-jupiter` stops at 1.21.4 on Central and is not in the 2.0.5 BOM (the README of the Keycloak library still names it) | Central metadata of both artifacts ; https://github.com/dasniko/testcontainers-keycloak (README) |
| `org.springaicommunity:mcp-server-security` | 0.1.14 (2026-08-06), **not used** | [verified] 0.x. Spring AI's documentation calls the project "work in progress ... community-driven ... not endorsed yet". Its POM is built against Boot 4.1.0, Security 7.1.0, Spring Framework 7.0.8 and MCP SDK 2.0.0, not against Boot 4.2 / Security 7.2 / SDK 2.2.0. [verified by run] it still compiled, started and gave 401 and tool calls with Boot 4.2.0 in a PoC. Documented limits: WebMVC only, STREAMABLE and STATELESS only (`MODERN` not mentioned), JWT only. Reason for not using it: a 0.x dependency out of line with the BOM, when Spring Security 7.2 plus an `azp` validator covers the need | https://repo1.maven.org/maven2/org/springaicommunity/mcp-server-security/maven-metadata.xml , its POM on Central , `spring-ai-docs/src/main/antora/modules/ROOT/pages/api/mcp/mcp-security.adoc` at spring-ai v2.1.0 |
| nimbus-jose-jwt | 10.9.1 (transitive, managed by Boot) | [verified by run] `mvn dependency:tree`. 10.11 (2026-11-27) exists on Central; it is deliberately not overridden: the BOM's version is used | https://repo1.maven.org/maven2/com/nimbusds/nimbus-jose-jwt/maven-metadata.xml |
| WireMock Spring Boot | 4.4.3 | [verified] see section 1. Used for a fake Keycloak (JWKS and `/token`) and the fake third party. Compatibility with Boot 4.2 and Jetty 12.1.15: [verified by run] the module's integration tests pass with it (locally and in run 46263594900). It brings `org.wiremock:wiremock-jetty12:3.13.2`, which brings `com.networknt:json-schema-validator` 1.5.9 and made the MCP server fail at start-up in tests (`NoClassDefFoundError com.networknt.schema.dialect.Dialects`); the module pins that library to 3.0.8, the version the MCP SDK 2.2.0 declares (3.0.9 is the latest on Central, 2026-11-03) | https://repo1.maven.org/maven2/org/wiremock/integrations/wiremock-spring-boot/maven-metadata.xml , `remediation-mcp-server/pom.xml` |
| ArchUnit (`com.tngtech.archunit:archunit-junit5`) | **1.5.1** (2026-09-25) | [verified] latest on Central when the module was written (author's check of `maven-metadata.xml`); [verified by run] the 21 rules of `ArchitectureTest` pass | https://repo1.maven.org/maven2/com/tngtech/archunit/archunit-junit5/maven-metadata.xml |
| JDK | 25 for the module | [verified by run] the module builds and tests on JDK 25.0.5.1 locally and on Temurin 25 in CI (`actions/setup-java`, run 46263594900). The research PoCs ran on JDK 21. Spring AI 2.1.0 is compiled for Java 17 | `.github/workflows/ci.yml` ; run 46263594900 |

### 10.2 Keycloak 26.8.2: standard token exchange

Sources are in the tag `26.8.2` of https://github.com/keycloak/keycloak. Nothing was executed.

- **Status [verified].** Standard token exchange **V2** (RFC 8693) is supported and on by default
  (`Profile.java`: `TOKEN_EXCHANGE_STANDARD_V2("Standard Token Exchange version 2", Type.DEFAULT, 2)`, feature
  `token-exchange-standard:v2`), since Keycloak 26.2.0 (`docs/documentation/release_notes/topics/26_2_0.adoc`). Legacy V1
  (`token-exchange`) is PREVIEW, off by default and deprecated since 26.6.0
  (`docs/documentation/upgrading/topics/changes/changes-26_6_0.adoc`). Delegation (`act`) is a PREVIEW feature
  (`token-exchange-delegation`).
- **Use cases of V2 [verified]** (`docs/guides/securing-apps/token-exchange.adoc`, comparison table): internal to internal
  (same realm) is supported. External to internal needs the JWT authorization grant; internal to external needs
  identity brokering; impersonation (`requested_subject`) is not implemented in V2
  (`StandardTokenExchangeProvider.supports()`). `resource` is not supported. `subject_token_type` must be
  `urn:ietf:params:oauth:token-type:access_token`.
- **Requesting client [verified].** Confidential client with the attribute `standard.token.exchange.enabled = "true"`
  (`server-spi-private/.../OIDCConfigAttributes.java`; read by `OIDCAdvancedConfigWrapper.isStandardTokenExchangeEnabled`,
  default `false`). A public client is refused. `serviceAccountsEnabled` is not required for the standard exchange.
  Reference realm in Keycloak's own tests: `testsuite/integration-arquillian/tests/base/src/test/resources/token-exchange/testrealm-token-exchange-v2.json`.
- **Subject token [verified].** It must contain the requesting client in `aud`, otherwise `403 access_denied` "Client is not within
  the token audience" (`AbstractTokenExchangeProvider.forbiddenIfClientIsNotWithinTokenAudience`). A subject token with `act` or
  `may_act` is rejected (`StandardTokenExchangeProvider.validateSubjectToken`). Hence the audience mapper on `frontend`.
- **`audience` [verified].** Must be an existing `client_id` of the realm (`invalid_client` "Audience not found" otherwise). It filters the
  `aud` of the result and cannot add one; an unavailable audience gives `invalid_request` "Requested audience not available"
  (`StandardTokenExchangeProvider.checkRequestedAudiences`).
- **Result [verified].** `sub` is kept, `azp` is the requesting client, no `act` in V2. Since 26.8.2, `exp` is capped at the subject token's `exp`
  unless `allowTokenExpirationAfterSubjectTokenExpiration` is set (`docs/documentation/upgrading/topics/changes/changes-26_8_2.adoc`,
  `StandardTokenExchangeProvider.capExpirationBySubjectToken`). Refresh tokens are refused by default. Revoking the subject token does not
  revoke the exchanged token.
- **Security [verified].** By default an exchange may ask for scopes and audiences that the subject token lacks ("upscoping"); the client
  policy executor `downscope-assertion-grant-enforcer` forces downscoping (`token-exchange.adoc`;
  `docs/documentation/server_admin/topics/clients/con-client-scopes.adoc`, "Downscoping"). "Full scope allowed" is deprecated and risky:
  disable it and define role scope mappings (`changes-26_8_0.adoc`). Since 26.8.2 protocol mapper changes through the Admin REST API
  need the manage-realm permission (`changes-26_8_2.adoc`).
- **Realm import [verified in the docs].** `${VAR}` environment substitution is possible in import files; only `*.json` files at the root of
  `/opt/keycloak/data/import` are read; an existing realm is not re-imported (`docs/guides/server/importExport.adoc`). The syntax of a
  default value in the substitution is [unverified].
- **[verified by run] against a real Keycloak 26.8.2 (run 46263594900, `local/keycloak/smoke.sh`, 37 checks, 0 failed; 34 checks in run 46261616816 before the `rogue-app`
  checks were added; image from quay.io).** The realm imported with `${MCP_CLIENT_SECRET}` substituted (the exchange authenticated with that secret
  and a wrong secret gave 401). A user token had `iss` pinned, `azp=frontend`, `aud` containing the server and not
  `remediation-api`, a lifetime of 300 s, a `sub`, a `jti`, and `resource_access.remediation-mcp-server.roles` equal to
  `[operator]` (alice) or `[viewer]` (bob). An `aud` of a single value is serialized as a **string**. The payload claim `typ` is
  `Bearer`. An `other-app` token had no server audience. The exchange returned `aud == ["remediation-api"]` exactly, the same
  `sub`, `azp=remediation-mcp-server`, `exp` not after the subject's, no `act`, no `resource_access`, an empty `scope`; a wrong
  secret gave 401, `audience=frontend` (not granted) 400, an `other-app` subject token 403.
- **[verified by run] `RealmTokenExchangeIT` (8 tests) in the same run**, on a real Keycloak started by Testcontainers:
  among them the refusal of `subject_token_type=...:jwt` and the assertion that the **JOSE header** `typ` of an access token is
  absent or `JWT`, which is what Spring's default `JwtTypeValidator` accepts. The test does not record which of the two it is.
  Do not confuse this header with the payload claim `typ=Bearer` above.
- **[unverified]** The exact JSON of the downscoping policy `downscope-assertion-grant-enforcer`: it is not in the realm.
  The syntax of a default value in `${VAR}` substitution. Whether the `basic` and `acr` client scopes are needed in a minimal
  realm: the import worked and `sub` is present, but the realm was not tried without them.
- **[verified by run] `rogue-app`** (a realm client whose token has the server audience and `azp=rogue-app`), run 46263594900: `smoke.sh` found
  `azp=rogue-app`, an `aud` containing `remediation-mcp-server`, and no role; `RealmTokenExchangeIT` (9 of 9) and `RemediationWithKeycloakIT` (7 of 7) passed,
  including `should_give_rogue_app_a_token_with_the_server_audience_but_another_authorized_party` and
  `should_answer_401_when_the_token_has_the_server_audience_but_comes_from_a_client_that_is_not_authorized`; `app-smoke.py` got 401 for it from the container.
- **[verified by run] Keycloak limit found by CI.** A client `description` is stored in a `VARCHAR(255)` column: a 275-character description made the realm import,
  and so Keycloak, fail at start-up (`Value too long for column "DESCRIPTION CHARACTER VARYING(255)"`, run 46263139257). `validate-realm.py` now checks every description.

### 10.3 Spring Security 7.2.0 and Spring Boot 4.2.0

Sources: tag `7.2.0` of spring-security and tag `v4.2.0` of spring-boot.

- **Starters [verified].** `spring-boot-starter-security` and `spring-boot-starter-security-oauth2-resource-server` (the old
  `spring-boot-starter-oauth2-resource-server` still exists but is deprecated); `spring-boot-starter-security-test` for tests.
- **Resource server properties [verified]** (`OAuth2ResourceServerProperties.Jwt`): `issuer-uri`, `jwk-set-uri`, `jws-algorithms` (default
  `RS256`), `audiences`, and others. With `jwk-set-uri` and `issuer-uri`, `iss` is checked without OIDC discovery. The validator chain adds
  `JwtTypeValidator.jwt()` (`typ` equal to `JWT` or absent) by default.
- **`exp` is optional by default [verified by run].** `JwtTimestampValidator.allowEmptyExpiryClaim = true` unless
  `setAllowEmptyExpiryClaim(false)` is called. Declaring a validator bean with that setting makes Boot use it.
- **Bearer sources [verified, verified by run].** `DefaultBearerTokenResolver` refuses the query string and the form body by default.
- **Token exchange classes [verified]** (module `oauth2/oauth2-client`): `TokenExchangeGrantRequest`,
  `RestClientTokenExchangeTokenResponseClient`, `TokenExchangeOAuth2AuthorizedClientProvider`,
  `AuthorizationGrantType.TOKEN_EXCHANGE`. Default parameters [verified by run]: `grant_type`, `requested_token_type`,
  `subject_token`, `subject_token_type` (and `scope` only if the registration has one); `audience` and `resource` are **not** sent by default.
  `subject_token_type` is `...:jwt` for a `Jwt` (Keycloak refuses it, see 10.2) and can be forced with `setParametersCustomizer`; `audience`
  is added with `addParametersConverter`. Client authentication `client_secret_basic` gave an `Authorization: Basic` header [verified by run].
  Documentation: `docs/modules/ROOT/pages/servlet/oauth2/client/authorization-grants.adoc`.
- **[verified by run] by this module.** `RestClientTokenExchangeTokenResponseClient` with `setRestClient(...)` taking a `RestClient` built from Boot's
  injected builder worked functionally (form, Basic, audience, no scope), but `NoTokenLeakIT` then failed: with `org.springframework.web.client` at
  DEBUG, `DefaultRestClient` printed the form, including `subject_token`, in clear (`Writing [{grant_type=[...], ..., subject_token=[eyJ...`). The module
  therefore uses a manual exchange (`KeycloakTokenExchanger`) that streams the body, which Spring does not print. This is an observation on this
  module, not a reading of the Spring source.
- **Interceptor trap [verified].** `OAuth2ClientHttpRequestInterceptor` sends the request **without** an `Authorization` header when no
  registration id is resolved or when the manager returns no token. This is why the server does not use it.
- **Authorized client cache [verified].** The default `InMemoryOAuth2AuthorizedClientService` is a `ConcurrentHashMap` with no eviction, key
  (registration id, principal name). The server does not use it.
- **Starter traps [verified].** With `spring.security.oauth2.client.registration.*`, Boot may create repositories, a default manager and a
  login filter chain. The server builds its `ClientRegistration` in code instead.
- **Logging.** The Spring Security 7.2 documentation has no guidance on token logging. `AbstractOAuth2Token` and `Jwt` do not
  override `toString()` and `AbstractAuthenticationToken#toString` prints `Credentials=[PROTECTED]` [verified]. [verified by run] At DEBUG,
  `org.springframework.web.client` printed a form body (see above) and the MCP SDK (`io.modelcontextprotocol.spec.McpSchema`) printed each received
  JSON-RPC message with its arguments; the module pins those loggers at INFO (`NoTokenLeakAtDefaultLevelsIT`). The logger `jdk.httpclient` at DEBUG does
  not print the JDK client's headers; that depends on the system property `-Djdk.httpclient.HttpClient.log` (**unverified**, no test).
- **401 header and metadata [verified by run].** Spring Security alone answers `WWW-Authenticate: Bearer resource_metadata="http://host/.well-known/oauth-protected-resource"`,
  and in 7.2 the endpoint itself is served by `OAuth2ProtectedResourceMetadataFilter` (added by `oauth2ResourceServer`): `ResourceServerSecurityIT` and the real jar of
  this module returned 200 with `authorization_servers` equal to the issuer and `resource` equal to the **root of the host**, not `/mcp`. The filter sets
  `tls_client_certificate_bound_access_tokens` to `true` by default; the module sets it to `false`.

### 10.4 Spring AI 2.1.0 MCP server and client

Sources: tag `v2.1.0` of spring-ai (`.adoc` files under `spring-ai-docs/src/main/antora/modules/ROOT/pages/api/mcp/`).

- **Starter [verified].** `org.springframework.ai:spring-ai-starter-mcp-server-webmvc`. It depends on `spring-boot-starter-web`, which Boot 4.2.0
  marks deprecated in favour of `spring-boot-starter-webmvc`. The module's `pom.xml` excludes it and uses `spring-boot-starter-webmvc`: [verified by run] the module builds and its tests pass that way (locally, and in run 46261616816).
- **Annotations [verified].** `org.springframework.ai.mcp.annotation.McpTool` and `McpToolParam` (module `spring-ai-mcp-annotations`). The old
  `org.springaicommunity.mcp.annotation` package is not Spring AI 2.1.0's.
  `@McpTool.McpAnnotations` has `readOnlyHint` (default `false`), `destructiveHint` (default `true`), `idempotentHint` (default `false`),
  `openWorldHint` (default `true`) [verified; the values were returned by `tools/list` in the PoC]. Declare all four.
- **Properties [verified in `McpServerProperties` and related classes]:** `spring.ai.mcp.server.protocol` = `SSE | STREAMABLE | STATELESS | MODERN`
  (Spring AI's own code default is `STREAMABLE`; **this module sets `MODERN` as its default**, `${REMEDIATION_MCP_PROTOCOL:MODERN}`; `MODERN` = revision 2026-07-28, new in 2.1.0), `type` = `SYNC | ASYNC`,
  `streamable-http.mcp-endpoint` (default `/mcp`), `tool-callback-converter` (default `true`: every `ToolCallback` and `ToolCallbackProvider` bean
  is also published as an MCP tool). The session idle timeout is not a property; it is set through a
  `McpServerCustomizer<WebMvcStreamableServerTransportProvider.Builder>` bean, and Spring AI ignores that bean under `MODERN`.
- **`MODERN` properties and behaviour [verified].** Prefix `spring.ai.mcp.server.modern` (`McpServerModernProperties`,
  `auto-configurations/mcp/spring-ai-autoconfigure-mcp-server-common/.../properties/` at spring-ai tag v2.1.0): `mcp-endpoint` (`/mcp`, POST only),
  `supported-versions` (default: the latest revision only), `subscriptions` (default `true`), `max-request-size` (default 16 MB), `keep-alive-interval` (30 s),
  `request-state-secret` (absent: a random key per instance), `discover-ttl` 0 and `discover-cache-scope` private, `list-ttl` 0. The module sets
  `subscriptions: false` and `max-request-size: 64KB`. In the SDK 2.2.0 sources (`io/modelcontextprotocol/modern/server/McpServer.java`, in the `mcp-core` sources jar) an
  `initialize` without a modern version is answered with `UNSUPPORTED_PROTOCOL_VERSION` ("this server does not support the initialize handshake"):
  the modern server is **not dual-era**. `ParamHeaderValidator` logs argument values at DEBUG when it rejects a parameter-header call (not used here).
  `ModernTransportLifecycle.stop()` (`.../McpServerModernWebMvcAutoConfiguration.java`) calls `WebMvcModernServerTransport.closeGracefully()`, which sets `closing = true`
  (`mcp/transport/mcp-spring-webmvc/.../WebMvcModernServerTransport.java`); nothing resets it in `start()` (found by the author as HTTP 503 after a context pause/restore).
- **Request thread [verified by run].** With `type: SYNC` on a servlet stack, tools run on the HTTP request thread
  (`McpServerAutoConfiguration.servletMcpSyncServerCustomizer` sets `immediateExecution(true)`), and `SecurityContextHolder` returns the
  `JwtAuthenticationToken` inside a `@McpTool` method. Not valid for `ASYNC`; `STATELESS` and `MODERN` with security are **unverified**.
- **Tool exceptions [verified, verified by run].** A `RuntimeException` (including `AccessDeniedException` from `@PreAuthorize`) becomes a
  `CallToolResult` with `isError=true` and a message the model can read, not an HTTP 403.
- **Tools from `@Bean` [verified by run].** A class with `@McpTool` methods and no stereotype is found if the `@Bean` method's return type is the
  concrete class; with `Object` the tools do not appear. [verified by run] A **package-private** tool class with package-private `@McpTool` methods is found and invoked (`RemediationFlowIT`: `tools/list` returns the four tools with their annotations).
- **Client [verified by run].** `McpSyncClient` with `transportContextProvider(Supplier<McpTransportContext>)` and a
  `McpSyncHttpClientRequestCustomizer` (`io.modelcontextprotocol.client.transport.customizer`) sets `Authorization: Bearer <jwt>` per request; one
  shared client used with two users delivered each identity. `spring.ai.mcp.client.initialized=true` (default) makes the context fail against a
  protected server (401 at start-up).
- **`_meta` leak [verified by run].** `SyncMcpToolCallback` converts the whole `ToolContext` (except the `exchange` key) into the `_meta` of the MCP
  request by default (`ToolContextToMcpMetaConverter.defaultConverter()`). A `ToolContextToMcpMetaConverter.noOp()` bean is documented
  (`mcp-client-boot-starter-docs.adoc`); `ReferenceHostIT` registers it and checks that a `ToolContext` entry (`tenant`) does not reach the server's `_meta`. The server itself has no MCP client, so the converter is a client-side concern.
- **[verified by run] by this module.** The MCP SDK validates tool arguments against the JSON schema **before** the application code runs: a missing or mistyped argument gives `isError=true` with a text that names the property or type, never the value. `type: SYNC` plus `protocol: MODERN` keeps the security context on the request thread and passed an earlier 3-test `ModernProtocolIT` with a fake Keycloak (locally and in CI); since the default switched, `ModernProtocolIT` has 12 tests and `StreamableFallbackIT` 10 (local run, JDK 25, below). With `STREAMABLE`, the client's `DELETE` that closes a session is not sent through the `transportContextProvider` (the calling thread's token is not available to it), so a host that reads the token from a `ThreadLocal` leaves the session open and the server's graceful shutdown waits (30 s). `spring.ai.mcp.server.tool-callback-converter: false` is set but not tested on its own (the application has no `ToolCallback` bean).
- **[verified by run] by this module, local run (JDK 25), default `MODERN`.** The default is proven with no property set (the modern transport bean is present, the
  session-based provider absent) and by mutation (default put back to `STREAMABLE`: `ModernProtocolIT` 10 red, `RemediationFlowIT` 17 in error, `ResourceServerSecurityIT` 2 red;
  restored). `server/discover` answers `supportedVersions == ["2026-07-28"]` (expected value from `schema/2026-07-28/schema.ts` `LATEST_PROTOCOL_VERSION`), 401 without a token, 200 with one;
  the 27-case audience matrix is replayed through it. No `Mcp-Session-Id` and no `initialize`. A classic `initialize` gets HTTP 400 and JSON-RPC `-32022`. Missing
  `MCP-Protocol-Version`, `Mcp-Method` or `Mcp-Name`: 400 `-32020`; no `params`: 400 `-32602`; unknown method: 404 `-32601`; body over 64 KB: 413. The Spring AI 2.1.0 client
  (`SyncModernMcpToolCallbackProvider`, `io.modelcontextprotocol.modern.client`) speaks the revision; a `ThreadLocal` token set by the `transportContextProvider` reaches the
  `McpHttpRequestCustomizer` through the `McpTransportContext` and goes in the header only; `ToolContextToMcpMetaConverter.noOp()` keeps a `ToolContext` entry out of the body
  (negative control with `defaultConverter()`: it goes in). At DEBUG, `io.modelcontextprotocol.modern.JsonRpc` prints a JWT passed as a tool argument; the logger is pinned at INFO.
  In CI ([run 46275886634](https://github.com/McKratt/execution-agent/actions/runs/46275886634), commit be9d9bc): the 16 real-Keycloak tests (9 + 7) and the container smoke (22 checks) passed on `MODERN`.
  **Not proven:** any real host, `Origin` validation, and the client auto-configuration
  `spring.ai.mcp.client.streamable-http.connections.<n>.protocol=MODERN` (the client starter is not a dependency of the module).
- **Client protocol.** `spring.ai.mcp.client.streamable-http.connections.<name>.protocol` is `LEGACY` (default) or `MODERN` [verified].

### 10.5 MCP specification and model platforms

Files are in https://github.com/modelcontextprotocol/modelcontextprotocol (`main`), published under
`modelcontextprotocol.io/specification/2026-07-28/...`.

- **Revision 2026-07-28 [verified]** (`docs/specification/2026-07-28/changelog.mdx`): no more `initialize` handshake and no `Mcp-Session-Id`
  (each request carries its version and capabilities in `_meta`), `server/discover`, no SSE resumption, `Mcp-Method` and `Mcp-Name` headers on
  POST; Dynamic Client Registration is deprecated in favour of Client ID Metadata Documents.
- **Authorization [verified]** (`docs/specification/2026-07-28/basic/authorization/index.mdx` and `security-considerations.mdx`): optional; HTTP
  servers "SHOULD conform"; the protected server is an OAuth 2.1 resource server; RFC 9728 metadata is a **MUST** with a `WWW-Authenticate: Bearer
  resource_metadata` challenge; audience validation is a MUST; `Authorization: Bearer` on every HTTP request; no token in the query string; no
  token passthrough. Token exchange (RFC 8693) is **not mentioned** (a search for "8693", "token exchange" and "on-behalf" found nothing).
  The only RFC 8693 use in the MCP ecosystem is the Enterprise-Managed Authorization extension, where the **client** exchanges
  (`modelcontextprotocol/ext-auth`, `specification/stable/enterprise-managed-authorization/2026-07-28/enterprise-managed-authorization.mdx`).
- **Tools [verified]** (`docs/specification/2026-07-28/server/tools.mdx`): servers MUST validate inputs, apply access control, rate limit and
  sanitize outputs; annotations are untrusted unless the server is trusted; there SHOULD be a human in the loop. `ToolAnnotations` defaults in
  `schema/2026-07-28/schema.ts`.
- **Anthropic MCP connector [verified]** (https://platform.claude.com/docs/en/agents-and-tools/mcp-connector, beta; beta headers
  `mcp-client-2026-09-15` or `mcp-client-2025-11-20`): `mcp_servers[].authorization_token` exists ("OAuth authorization token if required by the
  MCP server"); the API consumer handles the OAuth flow and refresh; only tool calls are supported; the server must be public over Streamable HTTP
  or SSE; `configs[tool].enabled=false` can deny tools; the connector "is not covered by ZDR arrangements". The page links to the 2025-11-25
  authorization specification. **Not stated, so [unverified]:** that the token is sent in the `Authorization` header, that it is invisible to the model,
  that it is not logged, and that the connector works with a server on 2026-07-28.
- **OpenAI [partly verified].** The MCP tool of the Responses API has `authorization` and `require_approval` fields (read in
  `src/openai/types/responses/tool.py` of https://github.com/openai/openai-python). The OpenAI documentation could not be read; visibility to the
  model, header transport and logging are **unverified**.
- **Amazon Bedrock / AgentCore:** **unverified** (documentation not reachable).
- **OWASP [verified; the MCP Top 10 is a beta].** MCP01:2025 (`OWASP/www-project-mcp-top-10`, `2025/MCP01-2025-Token-Mismanagement-and-Secret-Exposure.md`);
  LLM02:2026 and LLM03:2026 (`GenAI-Security-Project/GenAI-LLM-Top10`, `2026/final/LLM02_SensitiveInformationDisclosure.md`,
  `LLM03_ExcessiveAgency.md`).

### 10.6 Unverified points

1. Anthropic: header transport, invisibility to the model, logging and retention of the token (the connector is not covered by ZDR); compatibility of the
   connector with MCP 2026-07-28, the module's default, which refuses a classic `initialize` (the connector documentation links to 2025-11-25). Whether any real host speaks
   2026-07-28. OpenAI and Bedrock documentation.
2. The JSON of the downscoping policy `downscope-assertion-grant-enforcer`, which is **not done**; the syntax of a default value in `${VAR}` realm substitution;
   whether a minimal realm without the `basic` and `acr` scopes imports.
3. The exact value of the JOSE header `typ` of a Keycloak 26.8 access token: `RealmTokenExchangeIT` asserts it is absent or `JWT` (passed in runs 46261616816 and 46263594900)
   but does not record which.
4. The `docker.io/keycloak/keycloak:26.8.2` fallback image (never pulled by this project).
5. `STATELESS` with Spring Security; `type: ASYNC` and the security context; the Spring AI modern transport after a stop/start (known 503 bug, 10.4); `spring.ai.mcp.server.tool-callback-converter: false` on its own.
6. The JDK client's header log (`-Djdk.httpclient.HttpClient.log`) and the `jdk.httpclient` logger; `Origin` validation (DNS rebinding), which the MCP transport
   specification asks for and the module does not do.
7. Whether a real, non-WireMock third party would reject a POST with a body as the first request of an h2c upgrade (the module forces HTTP/1.1).
8. Everything outside the scope of run 46263594900: a real third-party service, `REMEDIATION_DRY_RUN=false` in the container, load, a real model platform,
   and the versions a real host supports.

### 10.7 CI runs and what they showed

All runs were started by hand (`workflow_dispatch`) on the branch `claude/eager-wright-p6u5po`; results are read from the job logs
(`gh api repos/McKratt/execution-agent/actions/runs/<id>/jobs`). Each failure was a real defect that the run found.

| Run | Commit | Result | Cause |
|---|---|---|---|
| [46259739625](https://github.com/McKratt/execution-agent/actions/runs/46259739625) | 3907197 (work-in-progress snapshot) | red: agent `build` and `mcp-server`; `keycloak-realm-smoke` green | `build` of the existing agent: HTTP 429 answers from Maven Central appear in its log (transient; the job passed in every later run). `mcp-server`: one failing test of the unfinished module, `RemediationFlowIT.should_answer_invalid_input_without_echo_when_the_arguments_are_hostile` |
| [46261616816](https://github.com/McKratt/execution-agent/actions/runs/46261616816) | 51bc774 | red: `mcp-server`; `keycloak-realm-smoke`, agent `build` and `docker` green | 82 of 83 integration tests green (surefire 124 of 124); `RealmTokenExchangeIT` 8 of 8; `RemediationWithKeycloakIT` 5 of 6: `should_scale_and_read_the_status_when_alice_is_an_operator` got `UPSTREAM_UNAVAILABLE` because of the h2c upgrade of the JDK client (ARCHITECTURE 8.8); fixed in 005988e |
| [46263139257](https://github.com/McKratt/execution-agent/actions/runs/46263139257) | 005988e | red: `keycloak-realm-smoke`, `mcp-server-app-smoke` and `mcp-server`; agent `build` and `docker` green | Keycloak did not start: the `rogue-app` client description had 275 characters (`Value too long for column "DESCRIPTION CHARACTER VARYING(255)"`); in `mcp-server`, `RealmTokenExchangeIT` had an initialization error and `RemediationWithKeycloakIT` 7 errors for the same reason. Fixed in 1f1e94d, and `validate-realm.py` now checks 255 characters |
| [46263594900](https://github.com/McKratt/execution-agent/actions/runs/46263594900) | 1f1e94d | **green, 6 of 6 jobs** | `mcp-server`: surefire 131, failsafe 90, 0 failures, 0 skipped; `RealmTokenExchangeIT` 9 of 9, `RemediationWithKeycloakIT` 7 of 7, `FirstRequestWithBodyIT` green; the checks "Keycloak ITs ran" (`tests > 0`, skipped, failures and errors all 0) and "no JWT in test output" (27 files scanned) passed. `keycloak-realm-smoke`: 37 passed, 0 failed. `mcp-server-app-smoke`: 21 passed, 0 failed (health, 401 with `resource_metadata`, metadata 200 with `authorization_servers == [http://localhost:8180/realms/remediation]`, `other-app` and `rogue-app` 401, alice's four tools and results, bob `DENIED` on restart, no JWT or client secret in responses; protocol `2025-06-18` proposed by the script and answered by the server, `protocol: STREAMABLE`). `mcp-server-docker`: image built. Agent `build` (102 unit and 24 integration tests) and `docker`: green |
| [46264297885](https://github.com/McKratt/execution-agent/actions/runs/46264297885) | 19f863d (a change to the diagram only) | **green, 6 of 6 jobs** (job list read; logs not re-read) | still the `STREAMABLE` default |
| [46275886634](https://github.com/McKratt/execution-agent/actions/runs/46275886634) | be9d9bc (revision-2026-07-28 default, D17) | **green, 6 of 6 jobs** | `mcp-server`: surefire 131, failsafe 110, 0 failures, 0 skipped; `RealmTokenExchangeIT` 9 of 9, `RemediationWithKeycloakIT` 7 of 7 against a real Keycloak 26.8.2 on the default protocol; `ModernProtocolIT` 12, `StreamableFallbackIT` 10, `ReferenceHostIT` 3; the "Keycloak ITs ran" step and the JWT scan (28 output files) passed. `keycloak-realm-smoke`: 37 passed, 0 failed. `mcp-server-app-smoke`: 22 passed, 0 failed (`server/discover` declared `['2026-07-28']`, no `Mcp-Session-Id` in any response, `other-app` and `rogue-app` 401, alice's tools, bob `DENIED`). `mcp-server-docker`: image built. Agent `build` (102 unit, 24 integration tests): green |

That table is the whole CI evidence: fully green runs on three commits, the last one on the revision-2026-07-28 default, all with a fake third-party service and no real model host. The module is a proof of concept and nothing here says
more than the tests of that run do. The first three rows show the value of the validation: each caught a defect that the local runs had not (a test of the unfinished
code, an HTTP/1.1 problem hidden by the order of the tests, and a realm file that Keycloak refused to import).

Still **not** shown by any run: the items in 10.6 (platform behaviour, MCP 2026-07-28 with a real host, a non-WireMock third party, dry-run off in the container, load).
