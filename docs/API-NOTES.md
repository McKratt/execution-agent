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
