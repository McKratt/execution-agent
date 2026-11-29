# Agent Monitoring (POC)

An AI-assisted monitoring agent. At a configurable interval it probes the applications it watches
with deterministic HTTP checks. When a check fails, it asks an LLM on **Amazon Bedrock** to
investigate the anomaly, find the probable cause and **propose** a fix. During the investigation
the model can use two tools: one reads more data from the application (HTTP GET, Basic auth,
allowlisted paths) and one warns the end users by e-mail. Each investigation ends as an incident
report in the logs and in the metrics.

> **Status: proof of concept.** The code was written against the APIs listed in
> [`docs/API-NOTES.md`](docs/API-NOTES.md). It was written where Maven Central could not be reached,
> then built by GitHub Actions: the first CI run (2026-11-29) passed `./mvnw -B verify` on Temurin
> 25 (24 integration tests, 0 failures) and built the Docker image. **Nothing has been run against
> real AWS Bedrock, a real guardrail, a real SMTP relay or a Kubernetes cluster yet.** See
> [Known limitations](#known-limitations).

Stack: Java 25, Spring Boot 4.2.0, Spring AI 2.1.0 (Bedrock Converse), AWS SDK for Java v2
2.55.14, Maven 3.10.2 (wrapper), Kubernetes (Kustomize).

## Contents

- [Architecture summary](#architecture-summary)
- [Prerequisites](#prerequisites)
- [Build and test](#build-and-test)
- [Running locally](#running-locally)
- [Configuration reference](#configuration-reference)
- [Changing the polling frequency](#changing-the-polling-frequency)
- [Container image](#container-image)
- [Kubernetes deployment](#kubernetes-deployment)
- [AWS IAM permissions](#aws-iam-permissions)
- [Security model](#security-model)
- [Observability](#observability)
- [Remediation MCP server](#remediation-mcp-server)
- [Known limitations](#known-limitations)
- [Next steps](#next-steps)

## Architecture summary

The code follows a hexagonal architecture ("Get Your Hands Dirty on Clean Architecture"):

- `application/domain` holds the model (records) and the services `MonitoringCycleService` and
  `AnomalyDetector`. It contains no Spring code.
- `application/port/in` holds `MonitoringCycle`. `application/port/out` holds `TargetProbe`,
  `TargetHttpClient`, `IncidentInvestigator`, `EndUserNotifier`, `ContentScreener` and
  `IncidentReportPublisher`.
- The adapters are:
  - `adapter/in/scheduler`: `@Scheduled`, fixed delay.
  - `adapter/out/http`: `RestClient` with HTTP Basic auth and the path allowlist.
  - `adapter/out/ai`: Spring AI `ChatClient`, the tools `fetchFromTarget` and `notifyEndUsers`,
    and structured output.
  - `adapter/out/guardrail`: Bedrock Guardrail on Converse and `ApplyGuardrail`.
  - `adapter/out/mail`: `JavaMailSender`.
  - `adapter/out/report`: a log line and metrics.

A monitoring cycle runs as follows:

1. Probe every check path of every target.
2. Run the deterministic checks: status, latency, expected body, actuator health `UP`.
3. If there is no anomaly, stop: **no LLM call**.
4. If there is an anomaly that was not already investigated within the cooldown, and the hourly
   investigation cap is not reached, call the AI investigator. The Converse call goes through the
   Bedrock Guardrail. Every piece of untrusted content is screened with `ApplyGuardrail` before
   the model sees it, and an e-mail written by the model is screened before it is sent.
5. Publish the incident report: the model's proposed fix plus whether the users were warned.

The diagrams (components and the sequence of a cycle), the design decisions and the threat model
are in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Prerequisites

- **JDK 25** (Temurin recommended). Maven comes from the wrapper, so run `./mvnw` and do not
  install Maven. If the wrapper scripts are missing in a checkout, regenerate them with
  `mvn -N wrapper:wrapper -Dtype=only-script -Dmaven=3.10.2`.
- **Docker** with Compose v2, for local development and for building the image.
- **An AWS account** with:
  - access to the Bedrock model you configure. The default is the EU cross-Region inference
    profile `eu.anthropic.claude-sonnet-4-5-20250929-v1:0`, used from `eu-central-2` (Zurich).
    The model must support tool use.
  - an **existing Bedrock Guardrail** in the same Region, with at least the **prompt attack**
    content filter on input. The same guardrail screens the e-mails written by the model with
    `ApplyGuardrail` and `source = OUTPUT`: give it **output-side** policies too (content filters
    with an `outputStrength`, and sensitive-information filters such as URL, e-mail address or
    password enabled for outputs), otherwise that screening has nothing to check. Publish a
    numbered version: use `DRAFT` only for experiments.
    Example to verify against the AWS CLI reference before use:
    ```bash
    aws bedrock create-guardrail --region eu-central-2 --name agent-monitoring \
      --blocked-input-messaging "Blocked by guardrail." \
      --blocked-outputs-messaging "Blocked by guardrail." \
      --content-policy-config '{"filtersConfig":[{"type":"PROMPT_ATTACK","inputStrength":"HIGH","outputStrength":"NONE"}]}'
    aws bedrock create-guardrail-version --region eu-central-2 --guardrail-identifier <GUARDRAIL_ID>
    ```
  - credentials. Locally that is an AWS profile. On EKS it is EKS Pod Identity or IRSA. The
    agent never uses static access keys.

## Build and test

```bash
./mvnw verify                 # compile, unit tests, integration tests, package
./mvnw test                   # unit tests only
./mvnw verify -Dit.test=HttpAdapterIT -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false   # one IT
```

- **Unit tests** are `*Test` classes run by Surefire in the `test` phase. They cover the domain
  logic (allowlist, anomaly rules, cooldown) and the adapters with stubs.
- Both plugins start the test JVM with `-javaagent:<mockito-core.jar>` (path set by the
  `maven-dependency-plugin` `properties` goal), as documented by Mockito for JDK 21+: the inline
  mock maker is not self-attached at runtime, which newer JDKs warn about and will refuse.
- **Integration tests** are `*IT` classes run by Failsafe in the `integration-test` phase. They
  use `@SpringBootTest` with `@ActiveProfiles("it")`
  (`src/test/resources/application-it.yaml`). WireMock replaces the monitored application and
  GreenMail replaces SMTP. Bedrock is replaced by a mocked `ChatModel` and a mocked
  `ContentScreener`. **No test calls AWS.**

CI (`.github/workflows/ci.yml`) runs `./mvnw -B verify` on Temurin 25 and builds the Docker image.
Dependabot (`.github/dependabot.yml`) updates Maven, Docker and GitHub Actions dependencies weekly.
It ignores the AWS SDK, which is kept aligned with Spring AI.

## Running locally

1. Start Mailpit and the WireMock demo target:

   ```bash
   docker compose up -d
   ```

   | Service | URL | Purpose |
   |---|---|---|
   | Mailpit | http://localhost:8025 (SMTP `localhost:1025`) | Shows every e-mail the agent sends |
   | WireMock | http://localhost:8089 (Basic `demo`/`demo`) | Demo monitored application, stubs in `local/wiremock/mappings` |

   The demo target serves the following endpoints:

   - `GET /actuator/health` returns `503 {"status":"DOWN","components":{"db":{"status":"DOWN"}}}`
     (WireMock scenario `demo-health`, initial state). This is the anomaly.
   - `GET /actuator/info` and `GET /actuator/metrics/http.server.requests` return healthy data
     that helps the analysis.
   - `GET /api/status` returns recent log-like events. One of them is a **prompt-injection
     sample**: it is meant to be withheld by the `ApplyGuardrail` screening and never reach the
     model.
   - Any request without valid Basic credentials returns `401`.

2. Run the agent with the `local` profile (`src/main/resources/application-local.yaml`). That
   profile polls every 30 s, turns dry-run off, sends e-mails to `ops-demo@example.com` in
   Mailpit, and targets `demo-app` at `http://localhost:8089`.

   ```bash
   export AWS_PROFILE=<your-profile>          # or any source of the AWS default credentials chain
   export AWS_REGION=eu-central-2
   export BEDROCK_GUARDRAIL_ID=<guardrail-id>
   export BEDROCK_GUARDRAIL_VERSION=1
   # optional: export BEDROCK_MODEL_ID=eu.anthropic.claude-haiku-4-5-20251001-v1:0
   SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
   ```

   About 5 s after start-up, the first cycle detects the anomaly and the investigation runs. The
   incident report shows up in the logs, and if the model decides users are impacted, an e-mail
   shows up in Mailpit. The same anomaly is not investigated again within
   `MONITORING_INVESTIGATION_COOLDOWN` (default 30 min).

3. Make the demo target healthy, or reset it:

   ```bash
   # WireMock 3.x admin API: set the scenario state
   curl -X PUT http://localhost:8089/__admin/scenarios/demo-health/state \
        -H 'Content-Type: application/json' -d '{"state":"Healthy"}'
   # back to DOWN
   curl -X POST http://localhost:8089/__admin/scenarios/reset
   ```

The agent can also run in a container next to the demo services. It uses the read-only mount of
`~/.aws` and `AWS_PROFILE`, and the container runs with your UID so that it can read the
credentials file:

```bash
export BEDROCK_GUARDRAIL_ID=<guardrail-id> BEDROCK_GUARDRAIL_VERSION=1 AWS_PROFILE=<your-profile>
LOCAL_UID=$(id -u) LOCAL_GID=$(id -g) docker compose --profile app up -d --build
```

For SSO profiles, run `aws sso login` on the host first: the read-only mount prevents token
refresh inside the container.

## Configuration reference

All configuration is YAML (`src/main/resources/application.yaml`). Every value that changes per
environment is an environment-variable placeholder. In Kubernetes, non-secret values come from
the ConfigMap and secrets from the Secret.

### `monitoring.*` (bound to `MonitoringProperties`, validated at start-up)

| Property | Environment variable | Default | Description |
|---|---|---|---|
| `monitoring.poll-interval` | `MONITORING_POLL_INTERVAL` | `PT5M` | Delay between the **end** of a cycle and the start of the next one (fixed delay, no overlap) |
| `monitoring.initial-delay` | `MONITORING_INITIAL_DELAY` | `PT30S` | Delay before the first cycle |
| `monitoring.investigation-cooldown` | `MONITORING_INVESTIGATION_COOLDOWN` | `PT30M` | The same anomaly (same fingerprint) of a target is not sent to the LLM again within this delay |
| `monitoring.notification-cooldown` | `MONITORING_NOTIFICATION_COOLDOWN` | `PT1H` | Minimum delay between two e-mails to the users of a target |
| `monitoring.max-investigations-per-hour` | `MONITORING_MAX_INVESTIGATIONS_PER_HOUR` | `20` | Cost guard: at most this many AI investigations start in any rolling hour, over all targets. Above it, an anomaly is reported once without AI analysis (status `NOT_INVESTIGATED`) and investigated in a later cycle if it is still there |
| `monitoring.scheduler.enabled` | `MONITORING_SCHEDULER_ENABLED` | `true` | Turns the periodic cycle on or off (off in integration tests) |
| `monitoring.http.max-response-bytes` | `MONITORING_HTTP_MAX_RESPONSE_BYTES` | `16384` | Maximum number of bytes read from a response body (probe and fetch tool) |
| `monitoring.ai.guardrail.id` | `BEDROCK_GUARDRAIL_ID` | **none, required** | Bedrock guardrail id or ARN |
| `monitoring.ai.guardrail.version` | `BEDROCK_GUARDRAIL_VERSION` | **none, required** | Guardrail version: a number (`[1-9][0-9]{0,7}`) or `DRAFT` |
| `monitoring.ai.guardrail.apply-to-converse` | `BEDROCK_GUARDRAIL_APPLY_TO_CONVERSE` | `true` | Attaches the guardrail to every Converse call. Untrusted content is screened with ApplyGuardrail regardless of this setting |
| `monitoring.ai.max-tool-calls` | `MONITORING_AI_MAX_TOOL_CALLS` | `10` | Maximum tool calls per investigation (feeds `spring.ai.tools.limits.max-total-tool-calls`) |
| `monitoring.notifications.from` | `MONITORING_NOTIFICATIONS_FROM` | `monitoring-agent@example.com` | Sender address |
| `monitoring.notifications.dry-run` | `MONITORING_NOTIFICATIONS_DRY_RUN` | `true` | E-mails are only logged (target, severity, subject, recipient count; never the body or addresses), never sent |
| `monitoring.notifications.max-subject-length` | none (fixed in YAML) | `150` | Longer subjects are truncated |
| `monitoring.notifications.max-body-length` | none (fixed in YAML) | `4000` | Longer bodies are truncated, before the fixed footer is added |
| `monitoring.targets` | `MONITORING_TARGETS_FILE` (file path) | one target built from `TARGET_*` | The monitored applications, see below |

### `monitoring.targets[*]`

`application.yaml` defines a single default target driven by `TARGET_*` variables. To monitor
several applications, use a targets file. Its path is set by `MONITORING_TARGETS_FILE` (default
`/config/targets.yaml`) and it is imported with `spring.config.import: optional:file:...`.
Kubernetes mounts it from `k8s/configmap-targets.yaml`. A list from a higher-priority source
**replaces the whole list**: Spring Boot never merges list items. Do **not** override single list
items with variables like `MONITORING_TARGETS_0_PASSWORD`. Use `${VAR}` placeholders inside the
YAML instead.

| Property | Default target variable | Default | Description |
|---|---|---|---|
| `name` | `TARGET_NAME` | `demo-app` | Unique id (`[a-z0-9][a-z0-9-]{0,62}`) |
| `base-url` | `TARGET_BASE_URL` | `http://localhost:8089` | Base URL. It is never provided by the LLM, and credentials are only ever sent there |
| `username` | `TARGET_USERNAME` | empty | HTTP Basic user. Empty means no authentication |
| `password` | `TARGET_PASSWORD` | empty | HTTP Basic password, from a Secret. It is masked in `toString()` and never logged or sent to the LLM |
| `check-paths` | none | `[/actuator/health]` | Paths probed at every cycle (required, not empty) |
| `allowed-paths` | none | `/actuator/health`, `/actuator/info`, `/actuator/metrics` | Path **prefixes** the AI may read: segment-boundary match, safe characters only, no `..`, `//`, `%`, `@`, `#` or scheme. Empty means the check paths |
| `expected-status` | none | `200` | Expected HTTP status |
| `max-latency` | `TARGET_MAX_LATENCY` | `PT2S` | Maximum acceptable latency |
| `expected-body-contains` | none | not set | Text every check body must contain |
| `expect-health-up` | none | `true` (YAML; `false` if omitted) | The body is an actuator health document that must report `UP` |
| `users-emails` | `TARGET_USERS_EMAILS` (comma-separated) | empty | The **only** possible e-mail recipients for this target |
| `connect-timeout` | none | `PT2S` | HTTP connect timeout |
| `read-timeout` | none | `PT5S` | HTTP read timeout |

### Spring AI, Bedrock, mail and HTTP

| Property | Environment variable | Value / default | Notes |
|---|---|---|---|
| `spring.ai.model.chat` | none | `bedrock-converse` | |
| `spring.ai.bedrock.aws.region` | `AWS_REGION` | `eu-central-2` | Spring AI's own default would be `us-east-1`, so the Region is set explicitly |
| `spring.ai.bedrock.aws.timeout` / `connection-timeout` / `socket-timeout` | none | `PT2M` / `PT5S` / `PT90S` | Applied by the custom `bedrockRuntimeClient` bean |
| `spring.ai.bedrock.converse.chat.model` | `BEDROCK_MODEL_ID` | `eu.anthropic.claude-sonnet-4-5-20250929-v1:0` | Model id or inference profile id |
| `spring.ai.bedrock.converse.chat.temperature` / `max-tokens` | none | `0.1` / `2048` | |
| `spring.ai.tools.limits.max-total-tool-calls` | via `MONITORING_AI_MAX_TOOL_CALLS` | `10` | |
| `spring.ai.tools.limits.max-calls-per-tool-default` | none | `6` | |
| `spring.ai.tools.limits.max-calls-per-tool[notifyEndUsers]` | none | `1` | At most one e-mail tool call per investigation |
| `spring.ai.tools.limits.on-limit-exceeded` | none | `return-error-response` | The model is told the limit is reached and must conclude |
| `spring.ai.tools.throw-exception-on-error` | none | `false` | Tool errors go back to the model as messages |
| `spring.ai.chat.client.observations.log-prompt` / `log-completion`, `spring.ai.chat.observations.log-prompt` / `log-completion` / `include-error-logging`, `spring.ai.tools.observations.include-content` | none | `false` | Prompts, completions and tool content are never logged |
| `spring.mail.host` / `port` | `SMTP_HOST` / `SMTP_PORT` | `localhost` / `587` | |
| `spring.mail.username` / `password` | `SMTP_USERNAME` / `SMTP_PASSWORD` | empty | From the Secret |
| `spring.mail.properties[mail.smtp.auth]` | `SMTP_AUTH` | `true` | |
| `spring.mail.properties[mail.smtp.starttls.enable]` | `SMTP_STARTTLS` | `true` | |
| `spring.http.clients.imperative.factory` | none | `jdk` | JDK `HttpClient` everywhere. The target adapters force HTTP/1.1 |
| `management.endpoints.web.exposure.include` | none | `health,info,prometheus` | |
| `spring.lifecycle.timeout-per-shutdown-phase` | none | `5s` | Graceful shutdown: web server drain |
| `spring.task.scheduling.shutdown.await-termination` / `await-termination-period` | none | `true` / `25s` | Graceful shutdown: a running monitoring cycle gets up to 25 s to finish (`terminationGracePeriodSeconds: 35` in the Deployment) |

Other environment variables: `SPRING_PROFILES_ACTIVE` (`local` for local development),
`AWS_PROFILE` (local only), and `JAVA_TOOL_OPTIONS` (JVM flags; the image default is
`-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp`).

## Changing the polling frequency

The cycle is triggered by `@Scheduled(fixedDelayString = "${monitoring.poll-interval}",
initialDelayString = "${monitoring.initial-delay}")`. The delay is measured from the end of one
cycle to the start of the next, so cycles never overlap. Both values accept ISO-8601 (`PT30S`,
`PT5M`, `PT1H`) or the simple format (`30s`, `5m`, `1h`). The effective interval is logged at
start-up.

- **Locally**: `MONITORING_POLL_INTERVAL=1m SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run`.
  The `local` profile sets `PT30S` in YAML, and environment variables take precedence over it.
- **Kubernetes**: edit `MONITORING_POLL_INTERVAL` in `k8s/configmap.yaml`, apply it, then
  restart the pod. A running pod does not pick up ConfigMap changes in its environment.

  ```bash
  kubectl apply -k k8s/
  kubectl -n agent-monitoring rollout restart deployment/agent-monitoring
  ```

- **Kustomize overlay** per environment, for example a dev environment that polls every 30 s
  (`overlays/dev/kustomization.yaml`, not included in the repository):

  ```yaml
  apiVersion: kustomize.config.k8s.io/v1beta1
  kind: Kustomization
  resources:
    - ../../k8s
  patches:
    - target:
        kind: ConfigMap
        name: agent-monitoring-config
      patch: |-
        - op: replace
          path: /data/MONITORING_POLL_INTERVAL
          value: PT30S
  ```

A shorter interval does not by itself raise LLM costs: the LLM is called only when a check
fails, at most once per anomaly fingerprint per `investigation-cooldown`, and at most
`max-investigations-per-hour` times per rolling hour in total. It does mean more HTTP probes
against the targets.

## Container image

```bash
docker build -t agent-monitoring:0.0.1-SNAPSHOT .
```

The `Dockerfile` is a multi-stage build:

1. `eclipse-temurin:25-jdk` builds the jar with `./mvnw` and a BuildKit cache mount for `~/.m2`.
   Tests are skipped here because CI runs them.
2. The jar is split into layers with
   `java -Djarmode=tools -jar application.jar extract --layers --destination extracted`.
3. The runtime is `eclipse-temurin:25-jre`, running as non-root UID/GID `10001`. The four layers
   are copied in order (`dependencies`, `spring-boot-loader`, `snapshot-dependencies`,
   `application`) and the image starts with `java -jar application.jar`. It runs with a
   read-only root filesystem and a writable `/tmp`. It contains no secrets.

`./mvnw spring-boot:build-image` (Cloud Native Buildpacks) also works as an alternative.

## Kubernetes deployment

The manifests are in `k8s/` (Kustomize, namespace `agent-monitoring`):

| File | Content |
|---|---|
| `namespace.yaml` | Namespace with the Pod Security Admission `restricted` level |
| `serviceaccount.yaml` | `agent-monitoring` ServiceAccount: IRSA annotation (commented) and Pod Identity notes |
| `configmap.yaml` | `agent-monitoring-config`: non-secret environment variables (`envFrom`) |
| `configmap-targets.yaml` | `agent-monitoring-targets`: `targets.yaml`, mounted read-only at `/config` |
| `secret.example.yaml` | **Example only** (`CHANGE_ME`). Not part of the kustomization |
| `deployment.yaml` | 1 replica, `Recreate`, hardened security context, probes, resources |
| `service.yaml` | ClusterIP on port 8080 for actuator and Prometheus |
| `networkpolicy.yaml` | Ingress from the `monitoring` namespace only. Egress to DNS, HTTPS (Bedrock, STS), SMTP and the targets |

Steps:

1. **Build and push the image**, then point Kustomize at it:
   ```bash
   cd k8s && kustomize edit set image agent-monitoring=<registry>/agent-monitoring:<tag> && cd ..
   ```
2. **Configure** `k8s/configmap.yaml` (Region, model, guardrail id and version, SMTP relay,
   sender, polling) and `k8s/configmap-targets.yaml` (targets, allowed paths, recipients). Adapt
   the target rules in `k8s/networkpolicy.yaml`.
3. **Create the AWS identity**: an IAM role with the permissions below, bound to the
   `agent-monitoring` ServiceAccount through **EKS Pod Identity**
   (`aws eks create-pod-identity-association ...`, no annotation needed) or **IRSA** (uncomment
   `eks.amazonaws.com/role-arn` in `serviceaccount.yaml`).
4. **Create the Secret** without committing it. The keys are listed in `secret.example.yaml`:
   ```bash
   kubectl create namespace agent-monitoring --dry-run=client -o yaml | kubectl apply -f -
   # agent-monitoring.env (outside Git): SMTP_USERNAME=..., SMTP_PASSWORD=..., SHOP_USERNAME=..., SHOP_PASSWORD=...
   kubectl -n agent-monitoring create secret generic agent-monitoring-secrets \
     --from-env-file=./agent-monitoring.env
   ```
   For a managed setup, use External Secrets Operator (for example backed by AWS Secrets Manager)
   or Sealed Secrets. Every `${...}` placeholder used in `targets.yaml` must exist as a Secret key,
   or the application fails at start-up.
5. **Deploy**: `kubectl apply -k k8s/`, then check
   `kubectl -n agent-monitoring logs deploy/agent-monitoring`.
6. Keep `MONITORING_NOTIFICATIONS_DRY_RUN: "true"` until the SMTP relay and the recipients are
   validated. In dry-run, e-mails are only logged, with the recipient count and no addresses.

**Why a single replica with `Recreate`:** the scheduler, the investigation de-duplication state
and the e-mail cooldowns are in memory. Two pods would probe and investigate twice, call the LLM
twice and e-mail users twice. `Recreate` guarantees the old pod is gone before the new one
starts. Scaling out requires leader election (ShedLock, or a Kubernetes `Lease`) plus shared
state.

Hardening in `deployment.yaml`:

- `runAsNonRoot` with UID/GID 10001 and seccomp `RuntimeDefault`.
- `readOnlyRootFilesystem`, `allowPrivilegeEscalation: false` and all capabilities dropped.
- An `emptyDir` for `/tmp`.
- `terminationGracePeriodSeconds: 35`: larger than the application's own shutdown budget (5 s web
  drain + 25 s for a running cycle).
- `automountServiceAccountToken: false`, because the agent does not call the Kubernetes API.
  IRSA and Pod Identity inject their own token; verify this on your cluster.
- `enableServiceLinks: false`.
- Resources: requests `100m` CPU and `384Mi` memory, limit `768Mi` memory.

## AWS IAM permissions

> **To confirm** against the Amazon Bedrock IAM documentation. The exact requirements were not
> verified (see `docs/API-NOTES.md`, section 5).

| Action | Resource | Used for |
|---|---|---|
| `bedrock:InvokeModel` | the inference profile ARN (`arn:aws:bedrock:<region>:<account>:inference-profile/<profile-id>`) **and** the foundation model ARN in every destination Region of a cross-Region profile (`arn:aws:bedrock:*::foundation-model/<model-id>`) | Converse (`call()`; streaming is not used) |
| `bedrock:ApplyGuardrail` | `arn:aws:bedrock:<region>:<account>:guardrail/<guardrail-id>` | `ApplyGuardrail` screening, and the guardrail attached to Converse |

Example policy (to confirm):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "InvokeModelThroughEuInferenceProfile",
      "Effect": "Allow",
      "Action": "bedrock:InvokeModel",
      "Resource": [
        "arn:aws:bedrock:eu-central-2:<ACCOUNT_ID>:inference-profile/eu.anthropic.claude-sonnet-4-5-20250929-v1:0",
        "arn:aws:bedrock:*::foundation-model/anthropic.claude-sonnet-4-5-20250929-v1:0"
      ]
    },
    {
      "Sid": "UseGuardrail",
      "Effect": "Allow",
      "Action": "bedrock:ApplyGuardrail",
      "Resource": "arn:aws:bedrock:eu-central-2:<ACCOUNT_ID>:guardrail/<GUARDRAIL_ID>"
    }
  ]
}
```

With an EU cross-Region inference profile, prompts may be processed in other EU Regions. Check
that this is acceptable for the data the agent handles.

## Security model

The LLM is treated as an **untrusted component** that only proposes. The following controls are
deterministic and live in code or configuration:

1. **The LLM runs only on anomalies.** Deterministic checks decide. The LLM is called at most once
   per anomaly fingerprint per `investigation-cooldown`.
2. **No secrets reach the model.** It never sees credentials, base URLs with secrets or recipient
   addresses. Target credentials stay in the HTTP adapter. Recipients stay in the mail adapter.
3. **`fetchFromTarget` is restricted:**
   - GET only, on the configured base URL only.
   - Path allowlist with segment-boundary prefixes, safe characters only.
   - No redirects (prevents SSRF and credential leaks to another host), a 16 KB size cap and
     timeouts.
   - Non-text content is omitted.
   - The content is screened with `ApplyGuardrail` (`source = INPUT`) and the screening **fails
     closed**: if the guardrail is unavailable, the content is withheld.
   - The content is wrapped in `<untrusted-data>` markers, and markers inside the content are
     neutralised.
4. **`notifyEndUsers` is restricted:**
   - The subject and body written by the model are screened with `ApplyGuardrail`
     (`source = OUTPUT`) before anything is sent, and the screening **fails closed**: blocked or
     unavailable means nothing is sent, the model is told so and cannot retry in the same
     investigation. (Converse guardrails do not evaluate tool-call arguments.)
   - Recipients come **from configuration only**.
   - One plain-text message per recipient, so recipients never see each other.
   - Length caps and a header-injection-safe subject.
   - A fixed "automated agent" footer.
   - A per-target cooldown, at most one call per investigation, and the dry-run flag (on by
     default in `application.yaml` and the ConfigMap).
5. **Tool calls and investigations are bounded:** at most 10 tool calls per investigation
   (`spring.ai.tools.limits.*`), and at most `max-investigations-per-hour` (20) investigations per
   rolling hour over all targets. Tool errors are returned to the model as text and are not thrown.
6. **The Bedrock Guardrail is on every Converse call.** It is attached by an AWS SDK
   `ExecutionInterceptor`, because Spring AI 2.1.0 has no native support. It checks user and
   assistant text and model output. A guardrail intervention gives a `BLOCKED_BY_GUARDRAIL`
   report, never a crash. Converse guardrails do **not** evaluate tool results, which is why
   untrusted content goes through ApplyGuardrail as well.
7. **No sensitive logging.** Prompt, completion and tool-content logging are off. The application
   never logs passwords, e-mail addresses, prompts, tool results or fetched content. Two
   deliberate exceptions, needed to operate the POC: the incident report line contains the
   model's `summary`, `probableCause` and `proposedFix` (each flattened to one line and capped at
   500 characters), and the dry-run line contains the e-mail **subject** (control characters
   removed, capped at 150 characters; never the body).
8. **Target-controlled text never reaches the prompt unscreened.** Body excerpts, fetched bodies
   and transport error messages are screened and wrapped as untrusted data. Finding descriptions
   (shown as plain text) contain only agent-generated text: the exception type of a transport
   error, and the health status only when it is a standard one (`UP`, `DOWN`,
   `OUT_OF_SERVICE`, `UNKNOWN`).
9. **No automatic remediation.** The agent proposes fixes, and nothing in the code can change the
   monitored application.
10. **Platform controls:**
   - non-root, read-only container
   - NetworkPolicy egress restrictions
   - no static AWS keys (Pod Identity or IRSA)
   - secrets only in a Kubernetes Secret, outside Git

The threat model (prompt injection, SSRF, e-mail abuse and exfiltration, credentials, cost
runaway) is in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#7-threat-model-summary).

## Observability

- **Actuator** on port 8080:
  - `/actuator/health`, without details.
  - `/actuator/health/liveness` and `/actuator/health/readiness`, used by the Kubernetes probes.
  - `/actuator/info`.
  - `/actuator/prometheus`.
- **Metrics** (Prometheus names):
  - `monitoring_incidents_total{target,severity,status}`: published incident reports.
  - `monitoring_guardrail_screenings_total{verdict="allowed|blocked|unavailable",source="input|output"}`:
    ApplyGuardrail results (`input`: untrusted content shown to the model; `output`: e-mails
    written by the model). A rise in `unavailable` means content is being withheld or e-mails are
    not sent (fail closed).
  - There is no dedicated investigation timer; use the Spring AI observation metrics below.
  - Spring AI / Micrometer observation metrics for chat client, model and tool calls (for example
    `gen_ai_client_operation_seconds` and `gen_ai_client_token_usage_total`). Check the exact
    names on `/actuator/prometheus`; they were not verified.
- **Logs:**
  - One structured line per incident report: WARN, or ERROR for HIGH and CRITICAL. It holds the
    target, status, severity, confidence, `usersNotified`, summary, probable cause, proposed fix
    and evidence count. A `NOT_INVESTIGATED` status means the hourly investigation limit was
    reached (a WARN line says so too).
  - The effective poll interval at start-up.
  - Prompt, completion and tool-content logging are disabled.

Scrape the Service from the `monitoring` namespace, which is the namespace allowed by the
NetworkPolicy, using the `prometheus.io/*` annotations or a `ServiceMonitor`.

## Remediation MCP server

> **Status: proof of concept, new, and separate from the monitoring agent.** This section was
> written from the design contract and from research notes (versions and sources in
> [`docs/API-NOTES.md`](docs/API-NOTES.md), section 10) while the code and the infrastructure
> files were being written in parallel. Nothing in it claims a test result.
> TODO-INTEGRATION: replace this note with the real status (build, unit tests, ITs, CI run)
> once the integration pass has run. The Keycloak integration tests need Docker, which the
> authoring sandbox does not have. The descriptions of tests and checks below state what the
> contract requires and what the tests are designed to prove, not results.

`remediation-mcp-server/` is an independent Maven project (`ch.poc:remediation-mcp-server:0.0.1-SNAPSHOT`,
Java 25, Spring Boot 4.2.0, Spring AI 2.1.0). It is an **MCP server** (Streamable HTTP, `/mcp`) that
runs remediation actions on a third-party service **on behalf of an authenticated user**. The
monitoring agent above is **not modified** and does not call it. The statement "no automatic
remediation" in the [Security model](#security-model) still holds for the agent only; the
reasoning is the decision D16 in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#8-remediation-mcp-server).

The server never trusts the model with an identity. A frontend application obtains a JWT from
Keycloak, the JWT reaches the server in the HTTP `Authorization` header of the MCP request, the
server validates it, and then **exchanges** it (RFC 8693) for a different token that is only
good for the third-party service.

![Remediation MCP server: the two tokens and the boundary the model does not cross](docs/architecture-mcp-remediation.svg)

The diagram is in French, like the user who asked for it. It is
[`docs/architecture-mcp-remediation.svg`](docs/architecture-mcp-remediation.svg) and follows the
light or dark theme of the viewer.

### What it does

| Tool | Parameters | MCP hints | Role needed |
|---|---|---|---|
| `get_service_status` | `service` | read-only | `viewer` or `operator` |
| `clear_service_cache` | `service` | idempotent, not destructive | `operator` |
| `restart_service` | `service` | destructive | `operator` |
| `scale_service` | `service`, `replicas` (1 to `remediation.max-replicas`) | destructive, idempotent | `operator` |

All four declare `openWorldHint=false`. The hints are only indications: the MCP specification says
that clients "MUST consider tool annotations to be untrusted unless they come from trusted
servers" (`docs/specification/2026-07-28/server/tools.mdx` in the
[MCP repository](https://github.com/modelcontextprotocol/modelcontextprotocol)). The real
control is the server-side policy (`RemediationPolicy`): a caller without a role is denied.

- `service` must match `[a-z0-9-]{1,40}` **and** be in the `remediation.services` allowlist. It is a
  name, never a URL (same principle as D6 and D7 for the agent).
- The model never sees free text from the third party, and its own input is never echoed back.
  Every tool returns the same closed shape:

  ```json
  {"outcome": "DONE", "message": "<fixed text>", "state": "RUNNING", "replicas": 3}
  ```

  `outcome` is one of `DONE`, `DRY_RUN`, `DENIED`, `UNKNOWN_SERVICE`, `INVALID_INPUT`,
  `COOLDOWN`, `RATE_LIMITED`, `UPSTREAM_UNAVAILABLE`. `state` is `RUNNING`, `DEGRADED`, `STOPPED`,
  `UNKNOWN` or `null`; `replicas` is an integer or `null`. Every exception becomes a closed
  `outcome`, so a Keycloak or third-party error text never reaches the model.
- **Dry-run is a property, never a tool parameter** (`remediation.dry-run`, default `true`). In
  dry-run the server still authenticates, applies the policy, the cooldown and the audit, and still
  performs the token exchange, but it does **not** send the mutating call to the third party.
  `get_service_status` always performs a real read.

### How the user's JWT reaches the server

The user wording was "receive the JWT from a third-party frontend application **through the model
call**". That sentence can be read three ways. The server contract does not depend on the reading:

> Any MCP client sends `Authorization: Bearer <JWT with aud = remediation-mcp-server>` on **every**
> HTTP request to `/mcp`.

The MCP authorization specification requires this: "authorization **MUST** be included in every
HTTP request from client to server" and access tokens "**MUST NOT** be included in the URI query
string" (`docs/specification/2026-07-28/basic/authorization/index.mdx`, section "Token
Requirements"). Reading (a) and reading (c) are two kinds of *host* that satisfy it.

| Reading | Who puts the JWT in the header | The model sees the JWT? | Status here |
|---|---|---|---|
| **(a)** The model platform relays the token | The platform (for example Anthropic's MCP connector) | Not by design, **but not verified** (see below) | Supported by the contract. Platform behaviour **not verified** |
| **(c)** The third-party application's backend (BFF) has its own MCP client | The backend's MCP client, from the current user's context | No: the token goes to an HTTP header, not to the prompt | Supported. Spring AI mechanism verified in a research PoC |
| **(b)** The model puts the JWT in the tool arguments | The model | Yes, by definition | **Refused** |

**(a) The model platform relays the token.** The frontend's backend calls the platform's API and
declares the MCP server there. Anthropic's MCP connector has an `authorization_token` field in
each `mcp_servers[]` entry: "OAuth authorization token if required by the MCP server", and "API
consumers are expected to handle the OAuth flow and obtain the access token prior to making the
API call" ([connector documentation](https://platform.claude.com/docs/en/agents-and-tools/mcp-connector)).
OpenAI's Responses API has an `authorization` field on its MCP tool (read in the official SDK,
`src/openai/types/responses/tool.py` of `openai/openai-python`; the OpenAI documentation could not
be read). What is **not verified**, and what the server cannot guarantee:

- that the platform sends this token in the `Authorization` header;
- that the model never sees it, and that it is not logged;
- that the connector works with a server on the MCP revision 2026-07-28. The connector
  documentation links to revision 2025-11-25. The server therefore runs the Streamable HTTP
  protocol with sessions (`spring.ai.mcp.server.protocol: STREAMABLE`). Spring AI's `MODERN`
  protocol (revision 2026-07-28) is only covered by a parameterised IT; TODO-INTEGRATION: state
  here whether that IT is green or `@Disabled`, and do not call `MODERN` supported without it.
- Data exchanged through the connector is retained under Anthropic's standard policy: "The MCP
  connector is not covered by ZDR arrangements" (same page). Bedrock/AgentCore: **not verified**.

To limit the damage if a platform does expose the token, the server accepts it **only** in the
header, requires `aud = remediation-mcp-server`, requires `exp` and an `azp` from an allowlist,
and the realm issues access tokens for 300 s. None of this stops the replay of a leaked token
before it expires. That residual risk is accepted for the POC (DPoP would address it; support on the
connector side is unknown). Recommendation: call the model API from the **backend**, not from the
browser, otherwise the JWT and the API key transit through the browser.

**(c) The backend has its own MCP client.** This is the reading we think is the most plausible: the
token travels *with* the tool call that the model decided, without passing *through* the model. With
Spring AI, the MCP client reads the current user's token on the calling thread
(`McpSyncClient` with `transportContextProvider`) and a `McpSyncHttpClientRequestCustomizer`
writes `Authorization: Bearer <JWT>`. A research PoC ran this with one shared client used with two
different users, and each identity reached the server (a research PoC test, `ClientIT`, kept outside this repository; see
[`docs/API-NOTES.md`](docs/API-NOTES.md), section 10.4). Two traps found there:

- Spring AI copies the whole `ToolContext` into the MCP `_meta` of the `tools/call` request by
  default (verified by that run). **Never put the token in a `ToolContext`.** Register
  `ToolContextToMcpMetaConverter.noOp()` on the client; that bean was not executed.
- `spring.ai.mcp.client.initialized` defaults to `true`, so the client calls `initialize` at start-up
  without any user and fails against a protected server (401).

The module is meant to include a reference-host test: a simulated `ChatModel` emits a `tool_call`,
a real MCP client sends the Bearer from the user's context, and the test checks that the JWT
appears neither in the prompt nor in `_meta`. TODO-INTEGRATION: confirm that this test exists and
is green.

**(b) A JWT passed as a tool argument is REFUSED.** A tool argument is written by the model. The
token would sit in the model's context, in the transcript, in the tool-call logs and within reach of a
prompt injection that asks the model to repeat it. Two OWASP documents say why:

- *OWASP MCP Top 10* (beta), MCP01:2025 Token Mismanagement and Secret Exposure: secrets in model
  memory or protocol logs "can expose sensitive environments"; attackers may get tokens "through
  prompt injection, compromised context, or debug traces"; a listed scenario is "System debug
  logs contain raw MCP payloads that include tokens passed in tool calls"
  ([source](https://raw.githubusercontent.com/OWASP/www-project-mcp-top-10/main/2025/MCP01-2025-Token-Mismanagement-and-Secret-Exposure.md);
  the project is in beta, not final).
- *OWASP Top 10 for LLM Applications 2026*, LLM02:2026 Sensitive Information Disclosure:
  "tool-call arguments, reasoning traces, retrieved chunks, multimodal output, logs, telemetry ...
  are all disclosure surfaces"
  ([source](https://raw.githubusercontent.com/GenAI-Security-Project/GenAI-LLM-Top10/main/2026/final/LLM02_SensitiveInformationDisclosure.md)).

No official MCP or Anthropic text was found that says literally "do not pass a JWT as a tool
argument"; the refusal rests on the specification (the token is a header) and on the two OWASP
documents above. In the server: the token is read **only** from the validated
`Authorization` header through Spring Security. The server never reads a token from `_meta`, from
the MCP transport context or from the tool arguments, and there is no tool that takes one. The test
matrix includes "token only in `_meta` or in an argument, no header" (expected: 401).
TODO-INTEGRATION: confirm that this case is green. (The MCP 2026-07-28 header feature `x-mcp-header`
must not be used with a secret either.)

### Running locally

Prerequisites: JDK 25 and, for Keycloak, Docker with Compose v2. Local ports: Keycloak
`127.0.0.1:8180`, the MCP server `8081`, the fake third party (WireMock) `8090`. Ports 8080 and 8089
stay reserved for the agent and its demo.

1. **Start Keycloak (realm `remediation`) and the fake third-party service.**

   ```bash
   docker compose -f local/keycloak/<compose-file> up -d --wait   # TODO-INTEGRATION: exact file name, and whether WireMock :8090 is in the same file
   ```

   The only realm file is `local/keycloak/realm/remediation-realm.json`. Compose and the
   Testcontainers tests both read it. Clients: `frontend` (public, PKCE; password grant allowed
   **for tests and local use only**), `remediation-mcp-server` (confidential, standard token
   exchange enabled), `remediation-api` (target of the exchanged token) and `other-app` (public;
   its token does **not** carry the server's audience, so it serves the negative tests). Client
   roles of `remediation-mcp-server`: `viewer`, `operator`. Users (POC passwords, local only):
   `alice`/`alice` is `operator`, `bob`/`bob` is `viewer`. The client secret is a substitution
   (`${MCP_CLIENT_SECRET}`), taken from the environment or a git-ignored `.env`.
   TODO-INTEGRATION: name of the example env file and its content.

   The Keycloak image is a Maven/system property, `keycloak.image`. The default is
   `quay.io/keycloak/keycloak:26.8.2`, a tag that could **not** be tested from the authoring sandbox
   (HTTP 403); the fallback is `docker.io/keycloak/keycloak:26.8.2`, whose tag was seen on Docker Hub.
   TODO-INTEGRATION: record which one the CI run actually pulled.

2. **Start the server** (dry-run stays on):

   ```bash
   export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64   # or any JDK 25
   export KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/remediation
   export KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/remediation/protocol/openid-connect/certs
   export KEYCLOAK_TOKEN_URI=http://localhost:8180/realms/remediation/protocol/openid-connect/token
   export MCP_CLIENT_SECRET=<value given to the realm>
   export REMEDIATION_TARGET_BASE_URL=http://localhost:8090
   export REMEDIATION_SERVICES=shop-api,billing-api
   ./mvnw -B -f remediation-mcp-server/pom.xml spring-boot:run   # TODO-INTEGRATION: confirm the goal works with the final pom
   ```

   The `iss` claim of a token must equal `KEYCLOAK_ISSUER_URI` exactly. A token obtained through
   `localhost:8180` and a server that reaches Keycloak under another host name (a compose network)
   see different issuers; that is why the JWKS and token URIs are separate properties from the
   issuer. TODO-INTEGRATION: how the compose file pins the Keycloak hostname.

3. **Get a user token** (password grant, local only; adapted from the Keycloak research,
   **not executed**):

   ```bash
   TOKEN=$(curl -s -X POST "http://localhost:8180/realms/remediation/protocol/openid-connect/token" \
     -d grant_type=password -d client_id=frontend -d username=alice -d password=alice | jq -r .access_token)
   ```

4. **Call the server with any MCP client** that can set a header, at `http://localhost:8081/mcp`
   with `Authorization: Bearer $TOKEN`. Without a token the server answers `401` with a
   `WWW-Authenticate: Bearer resource_metadata="..."` header (RFC 9728). With Spring Security 7.2
   alone this was observed in a research PoC, not yet on this module (TODO-INTEGRATION).
   With `alice`, `restart_service` returns `DRY_RUN` and sends nothing. With `bob`, it returns
   `DENIED`. Set `REMEDIATION_DRY_RUN=false` to let the mutating calls reach the fake third party.

### Configuration reference (`remediation-mcp-server/src/main/resources/application.yaml`)

All configuration is YAML. The environment variables below are the placeholders used in it.

| Property | Environment variable | Default | Description |
|---|---|---|---|
| `remediation.dry-run` | `REMEDIATION_DRY_RUN` | `true` | Mutating calls are not sent to the third party. Never a tool parameter |
| `remediation.services` | `REMEDIATION_SERVICES` (comma-separated) | none | Allowlist of service names, for example `[shop-api, billing-api]` |
| `remediation.max-replicas` | none | `10` | Upper bound of `scale_service.replicas` (lower bound is 1) |
| `remediation.cooldown` | none | `PT1M` | Minimum delay between two identical requests of the same (`sub`, action, service) |
| `remediation.rate-limit.max-calls` | none | `20` | Calls allowed per `sub` in the window; refusals count |
| `remediation.rate-limit.window` | none | `PT1M` | Sliding window of the rate limit |
| `remediation.idp.token-uri` | `KEYCLOAK_TOKEN_URI` | none | Keycloak token endpoint used for the exchange |
| `remediation.idp.client-id` | none | `remediation-mcp-server` | Confidential client that performs the exchange |
| `remediation.idp.client-secret` | `MCP_CLIENT_SECRET` | none | Secret of that client. Never logged |
| `remediation.idp.target-audience` | none | `remediation-api` | The only audience requested at the exchange |
| `remediation.idp.authorized-parties` | none | `[frontend]` | Allowed `azp` values of the incoming token |
| `remediation.idp.connect-timeout` / `read-timeout` | none | see `application.yaml` | Timeouts of the exchange call. TODO-INTEGRATION: values |
| `remediation.target.base-url` | `REMEDIATION_TARGET_BASE_URL` | none | Base URL of the third-party service. Never given by the model |
| `remediation.target.connect-timeout` / `read-timeout` | none | see `application.yaml` | Timeouts of the third-party calls. TODO-INTEGRATION: values |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `KEYCLOAK_ISSUER_URI` | none | Expected `iss` |
| `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` | `KEYCLOAK_JWK_SET_URI` | none | Where the signing keys are fetched |
| `spring.security.oauth2.resourceserver.jwt.audiences` | none | `remediation-mcp-server` | Expected `aud` (at least one match) |
| `spring.ai.mcp.server.protocol` | none | `STREAMABLE` | Pinned. `MODERN` (revision 2026-07-28) is not claimed as supported |
| `spring.ai.mcp.server.type` | none | `SYNC` | Pinned: the tools run on the request thread, where the security context is available |
| `spring.ai.mcp.server.streamable-http.mcp-endpoint` | none | `/mcp` | MCP endpoint |
| `spring.ai.mcp.server.tool-callback-converter` | none | `false` | Do not publish other Spring AI tool beans as MCP tools |
| `server.shutdown` | none | `graceful` | |

The incoming JWT is validated for its signature (JWKS), `iss`, `aud`, a **mandatory** `exp` and
`azp`. The mandatory `exp` needs code: by default Spring Security accepts a JWT that has no `exp`
(`JwtTimestampValidator.allowEmptyExpiryClaim` is `true`, verified by running a test in the research).

### Security model of the server

Details, threats and limits are in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#8-remediation-mcp-server).

1. **Authentication is in front of everything.** No valid, audience-restricted JWT, no tool call.
2. **Two different tokens.** The incoming token (T1) is never sent to the third party. The server asks
   Keycloak for a token T2 whose `aud` is exactly `remediation-api` (RFC 8693, standard token
   exchange V2). The MCP specification forbids the passthrough: "The MCP server MUST NOT pass
   through the token it received from the MCP client"
   (`docs/specification/2026-07-28/basic/authorization/security-considerations.mdx`). The
   specification neither recommends nor forbids token exchange; it only says that the upstream
   token is "a separate token, issued by the upstream authorization server".
3. **No fallback identity.** If the exchange fails, no request goes to the third party and the tool
   returns `UPSTREAM_UNAVAILABLE`. There is no `client_credentials` fallback and the exchange client has
   no service account (`serviceAccountsEnabled=false`).
4. **The exchange never asks for a `scope`.** Keycloak lets an exchange ask for scopes that the
   subject token lacks unless a client policy forbids it. The realm uses
   `fullScopeAllowed=false` and no optional scope for `remediation-mcp-server`. The policy
   `downscope-assertion-grant-enforcer` is a **second step** and is not in the initial realm import.
5. **Rights come from roles, in the domain.** `operator` reads and writes, `viewer` reads, anything else
   is `DENIED`. The role is read from `resource_access.remediation-mcp-server.roles` of the JWT
   (its exact location in a real Keycloak token is checked by the real-Keycloak IT).
6. **Bounded and audited.** Allowlist, `replicas` bounds, per-(`sub`, action, service) cooldown, per-`sub`
   rate limit, dry-run by default, timeouts, no redirects on the outgoing client, and a structured
   audit event (timestamp, `sub`, `azp`, `jti` if present, action, service, validated parameters,
   decision, downstream status). **The audit never contains a token, a secret or a downstream body.**
7. **No token in logs.** The tests are designed to run with DEBUG on the Spring Security, web client,
   Spring AI MCP, MCP SDK and JDK HTTP client loggers and to assert that neither token nor client secret
   appears. CI is also meant to grep the test output for the JWT prefix.
8. **Actuator:** only `health`, in a separate filter chain.

### Human confirmation belongs to the host

The server has no human-in-the-loop step. The Anthropic connector supports only tool calls
("only tool calls are currently supported"), so MCP elicitation is not available through it.
Destructive tools (`restart_service`, `scale_service`) should therefore be gated by the host:

- Anthropic connector: disable the tool in the toolset (`configs[tool].enabled=false`); the
  documentation recommends denylisting write or destructive tools "when you want a human
  confirmation step before state changes";
- OpenAI Responses: the MCP tool has a `require_approval` field (read in the official SDK);
- or an approval step in the host application's own UI.

The server-side protections are dry-run by default, the policy and the cooldown. The MCP
specification says there "SHOULD always be a human in the loop with the ability to deny tool
invocations" (`server/tools.mdx`); that is a client-side SHOULD, not a server guarantee.

### Tests

```bash
./mvnw -B -f remediation-mcp-server/pom.xml verify          # unit tests, then integration tests
./mvnw -B -f remediation-mcp-server/pom.xml test            # unit tests only
```

- `*Test` classes (Surefire) cover the domain (`ServiceName`, `Caller`, `RemediationPolicy`), the application
  services (cooldown and rate limit with an injected `Clock`), the outgoing adapter without a security
  context (fail closed, no HTTP call) and ArchUnit rules.
- `*IT` classes (Failsafe, `@SpringBootTest`) use WireMock for a fake Keycloak (JWKS and `/token`) and for the fake
  third party, with RS256 JWTs signed in the test. They cover the audience matrix (the correct token is
  accepted; missing `aud`, `aud=other`, the downstream token replayed, `azp` outside the allowlist,
  wrong `iss`, no `exp`, expired, another key, `alg` none or HS256, token in the query string and
  token only in `_meta` are rejected), the proofs that the incoming token never reaches the third
  party, the dry-run behaviour, redirects not followed and session reuse with another user's token.
- Two ITs run against a **real Keycloak** (Testcontainers 2.0.5 and `testcontainers-keycloak` 4.4.1):
  `RealmTokenExchangeIT` (no Spring: password grant of `alice`, direct exchange, assertions on the
  claims) and `RemediationWithKeycloakIT` (end to end: `alice` works, `bob` is `DENIED` with no
  downstream call, `other-app` gets 401). They need Docker. Without Docker they are **skipped
  with an explicit message**, unless `-Drequire.docker=true` is set, in which case they **fail**.
  CI sets that property.
- Test output goes to files (`target/*-reports/*-output.txt`), which CI scans for JWTs.

TODO-INTEGRATION: add the real numbers (tests run, skipped) and say which of these tests ran where. Only
the CI run can execute the real-Keycloak tests; the authoring sandbox has no Docker daemon.

### CI

TODO-INTEGRATION: names of the new job(s) in `.github/workflows/ci.yml` and what they run. The design
calls for: `./mvnw -B -f remediation-mcp-server/pom.xml verify` with `-Drequire.docker=true`, an upload of the
reports on failure, a check that the real-Keycloak tests were not skipped, a grep for JWTs in the
test output, a build of the module's Docker image, and a Compose smoke test (password grant, then an
exchange, with `jq` on `aud`). The existing `build` and `docker` jobs are unchanged.

### Limitations specific to this server

The list with sources is in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#88-known-limitations).
In short:

- **Same realm assumption (H3).** The user's token must come from the same Keycloak realm.
  Standard token exchange V2 supports internal-to-internal exchange only. A third party with its
  own identity provider needs the JWT authorization grant or identity brokering, which this POC
  does not implement.
- **Platform behaviour is unverified** (header, invisibility to the model, logging, MCP revision
  2026-07-28), as described above.
- **A leaked token is replayable until it expires** (300 s in the realm).
- **No token cache.** Every call costs one exchange and one downstream call; a bounded cache is a
  possible evolution.
- **State is in memory** (cooldown, rate limit, MCP sessions): single replica.
- **The `typ` header of Keycloak access tokens against Spring's default type check, and the exact
  location of the roles in the token, are not verified** until the real-Keycloak IT has run.
- **Keycloak has no LTS**; only the latest minor version receives fixes.

## Known limitations

- **Only built and tested in CI.** The first GitHub Actions run passed the build, the tests (all
  Bedrock, SMTP and target calls are mocked) and the Docker image build. The manifests in `k8s/`
  were never applied to a cluster, and the application was never started against real AWS
  services.
- **Single replica, in-memory state.** After a restart the de-duplication state, the hourly
  investigation budget and the e-mail cooldowns are lost: an ongoing incident is investigated
  again and users may be e-mailed again. There is no high availability, and there is a monitoring
  gap during rollouts (`Recreate`).
- **Reports are only logged and counted.** There is no persistence, ticketing or chat
  integration.
- **Flapping targets:** recovery clears the incident state, so a target that alternates between
  failing and recovering triggers a new investigation at each failure. The global cap
  (`max-investigations-per-hour`, default 20) bounds the cost, but the slots are taken first come,
  first served (targets in configuration order): one flapping target can use them and delay the
  investigation of others (their anomalies are still reported, as `NOT_INVESTIGATED`). There is
  no token budget.
- **Model-written text in two log lines.** The incident report line (summary, probable cause,
  proposed fix; capped) and the dry-run line (e-mail subject; capped) contain text written by the
  model. This is a deliberate POC choice (see the security model); route these logs accordingly.
- **E-mail screening depends on the guardrail's output policies.** The subject and body are
  screened with `ApplyGuardrail` (`source = OUTPUT`), but a guardrail with only the prompt-attack
  filter (an input filter) lets everything through. The length caps, sanitisation, footer, fixed
  recipients, cooldown and dry-run still apply.
- **Guardrail coverage is assumed, not tested.** It is not verified that the prompt-attack filter
  catches every injection through `ApplyGuardrail` with `source = INPUT`, which policies apply to
  `source = OUTPUT`, whether the prompt-attack filter evaluates Converse user messages without
  `guardContent` tags, or how the guardrail behaves with cross-Region inference. The demo
  `/api/status` stub is the place to test it.
- **IAM actions to confirm** (see above). The model must support tool use in the chosen Region.
- **Targets are probed sequentially within a cycle,** so a slow target delays the others, up to
  its timeouts. On shutdown a running cycle gets 25 s to finish; a longer investigation (up to the
  2-minute Bedrock call timeout) is abandoned and its report is lost.
- **Transport error details may name hosts.** The (screened, wrapped) transport error detail
  shown to the model can contain the target host name from the JDK exception message (user-info
  is masked); the base URL itself is never put in the prompt.
- **`/actuator/prometheus` is unauthenticated.** Access is restricted by the NetworkPolicy only.
- **Secrets are environment variables.** They are readable by anyone allowed to `exec` into the
  pod. Mounting them as files would be stricter.
- **NetworkPolicy cannot filter by FQDN:** 443 and the SMTP port are open to any address. See the
  comments in `k8s/networkpolicy.yaml`.

## Next steps

- **Leader election** (ShedLock with a JDBC or Redis lock, or a Kubernetes `Lease`) and shared
  state, to allow more than one replica.
- **Persistence and routing of reports:** a database, ticketing (Jira, ServiceNow), Slack or
  Teams, and links to dashboards.
- **Human in the loop:** `@Tool(requiresConfirmation = true)` on `notifyEndUsers` (Spring AI 2.1),
  so that an operator approves user e-mails.
- **More signals:** logs, traces and metrics through OpenTelemetry. Read-only observability
  backends exposed to the agent through **MCP** servers (Prometheus, Loki, Tempo), with the same
  allowlist and screening rules.
- **Budget controls:** a token budget and per-target fairness on top of the global hourly
  investigation cap, with metrics and alerts on LLM cost.
- **Evaluation:** a set of recorded incidents to measure the quality of the analysis and
  regressions when the prompt or model changes.
- **Startup:** a JDK AOT cache (`-XX:AOTCache`, see the Spring Boot "Dockerfiles" reference).
- **Secrets as files** with the Secrets Store CSI driver instead of environment variables.
