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

> **Status: proof of concept, new, and separate from the monitoring agent.** Versions and sources of
> the facts below are in [`docs/API-NOTES.md`](docs/API-NOTES.md), section 10. What has actually been run:
>
> - **Locally, JDK 25**, by the author in a sandbox without Docker:
>   `./mvnw -B -f remediation-mcp-server/pom.xml clean verify` gave 131 unit tests (Surefire) and
>   110 integration tests (Failsafe), 0 failures, 16 skipped, with the revision-2026-07-28 default described
>   below. The 16 skipped are the two classes that need a real Keycloak (`RealmTokenExchangeIT`,
>   `RemediationWithKeycloakIT`).
> - **GitHub Actions, [run 46263594900](https://github.com/McKratt/execution-agent/actions/runs/46263594900)**
>   (commit 1f1e94d, started by hand with `workflow_dispatch`; at that commit the server still defaulted to
>   `STREAMABLE`): all 6 jobs green. In `mcp-server`, the
>   Surefire run (131 tests) and the Failsafe run (90 tests) had 0 failures and **0 skipped**, among them
>   `RealmTokenExchangeIT` (9 of 9) and `RemediationWithKeycloakIT` (7 of 7) against a real Keycloak 26.8.2
>   started by Testcontainers. `keycloak-realm-smoke` ran 37 checks of `local/keycloak/smoke.sh`, 0 failed.
>   `mcp-server-app-smoke` built the server's container from `remediation-mcp-server/Dockerfile`, started it with
>   the Compose profile `app` and ran 21 checks of `local/keycloak/app-smoke.py` against it, 0 failed.
>   `mcp-server-docker` (image build) was green too.
> - **GitHub Actions, [run 46275886634](https://github.com/McKratt/execution-agent/actions/runs/46275886634)**
>   (commit be9d9bc, `workflow_dispatch`; the server defaults to the revision 2026-07-28): all 6 jobs green. In `mcp-server`:
>   Surefire 131 and Failsafe 110 tests, 0 failures, **0 skipped**, among them `RealmTokenExchangeIT` (9 of 9) and
>   `RemediationWithKeycloakIT` (7 of 7) against a real Keycloak 26.8.2, `ModernProtocolIT` (12), `StreamableFallbackIT` (10) and
>   `ReferenceHostIT` (3); the step "Keycloak ITs ran" (skipped, failures and errors all 0) and the JWT scan (28 output files) passed.
>   `keycloak-realm-smoke`: 37 checks, 0 failed. `mcp-server-app-smoke`: the container, built from the Dockerfile, passed 22
>   checks of `app-smoke.py` on the default protocol, 0 failed: `server/discover` declared `2026-07-28`, and no response carried a
>   `Mcp-Session-Id`. `mcp-server-docker` and the agent's jobs green.
> - **Scope of that evidence.** One run on one commit, with a fake third party (WireMock). It shows that this
>   proof of concept behaves as described in those tests; it says nothing about production use, a real
>   third-party service, a real model platform or load. The earlier runs, including three that failed for real
>   defects (a test of the work in progress, an HTTP/1.1 problem, and a Keycloak realm that did not import),
>   are listed in [`docs/API-NOTES.md`](docs/API-NOTES.md#107-ci-runs-and-what-they-showed), section 10.7.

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

### Choosing the protocol (read this before connecting a host)

By explicit choice of the user, the server speaks **by default the MCP revision 2026-07-28 (Spring AI
`protocol: MODERN`)**. The previous protocol is a one-line switch:

| `REMEDIATION_MCP_PROTOCOL` | Spring AI protocol | What the server speaks | Host requirement |
|---|---|---|---|
| unset or `MODERN` (default) | `MODERN` | revision 2026-07-28: no `initialize`, no `Mcp-Session-Id`, one HTTP `POST /mcp` per message | the host must speak revision 2026-07-28 |
| `STREAMABLE` | `STREAMABLE` | the earlier Streamable HTTP with sessions (`initialize`, `Mcp-Session-Id`) | a host of an earlier revision |

The server runs **one protocol at a time** (set the variable, restart). It is **not dual-era**: with the default,
a classic `initialize` request is refused (HTTP 400, JSON-RPC error `-32022`, "Unsupported protocol version ...:
this server does not support the initialize handshake; supported protocol versions: 2026-07-28"). A host that
only speaks an earlier revision therefore cannot use the default and needs `REMEDIATION_MCP_PROTOCOL=STREAMABLE`; the
symmetric case holds too (a 2026-07-28 client against the `STREAMABLE` fallback fails). Both facts are covered by tests
(`ModernProtocolIT`, `StreamableFallbackIT`), run locally.

**What this means for hosts: whether a real host speaks revision 2026-07-28 is not known here, and nothing was tried
with a real model platform.** The Anthropic MCP connector documentation links to revision 2025-11-25; whether the
connector accepts a server on 2026-07-28 is **unknown** (not verified). Check the host first, and use the
`STREAMABLE` fallback if it does not. The Spring AI 2.1.0 MCP **client** can speak the 2026-07-28 revision (the reference-host
test below uses it).

On the wire (captured from a real exchange of the SDK's client by `ModernProtocolIT`): each request carries
`Authorization: Bearer <JWT>`, `MCP-Protocol-Version: 2026-07-28`, `Mcp-Method: <method>` and, for `tools/call`,
`Mcp-Name: <tool>`; the body carries `params._meta` with `io.modelcontextprotocol/protocolVersion` and
`io.modelcontextprotocol/clientCapabilities`. `server/discover` answers `supportedVersions == ["2026-07-28"]`; the replies
seen were `application/json`. A missing header or a mismatch gives 400 (`-32020`), missing `params` 400 (`-32602`),
an unknown method 404 (`-32601`), a body over 64 KB 413. A tool result is JSON text in `result.content[0].text`.

```bash
# server/discover against the default protocol (shape taken from the captured exchange; this curl was not run as such)
curl -s -X POST http://localhost:8081/mcp \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -H 'MCP-Protocol-Version: 2026-07-28' -H 'Mcp-Method: server/discover' \
  -d '{"jsonrpc":"2.0","method":"server/discover","id":1,"params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}}}'
```

Without a token, `server/discover` gets 401 with `WWW-Authenticate: Bearer resource_metadata=...`, like any other request.
Two consequences of the default: there is **no MCP session**, so the session cap of 1000 and the host-side session-close trap
described below do not exist (they stay true with the `STREAMABLE` fallback); and the server sets
`subscriptions: false` (no long-lived server-to-client stream, which would also hold the graceful shutdown) and
`max-request-size: 64KB`.

### What it does

| Tool | Parameters | MCP hints | Role needed |
|---|---|---|---|
| `get_service_status` | `service` | read-only, idempotent | `viewer` or `operator` |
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
  `outcome`, so a Keycloak or third-party error text never reaches the model. One exception to "closed":
  the MCP SDK validates the arguments against the tool's JSON schema **before** the server code runs.
  A missing or mistyped argument therefore gives an MCP error result (`isError=true`) whose text names the
  property or the type (for example `required property 'service' not found`), never the value
  (checked by the author with a hostile value). Those calls are not counted by the rate limit.
- **Checks run in a fixed order:** rate limit (every call counts, refused ones too), role policy (so that
  an unauthorized caller learns nothing about the services), service name format, allowlist, replica
  bounds, cooldown, then the call.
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
| **(c)** The third-party application's backend (BFF) has its own MCP client | The backend's MCP client, from the current user's context | No: the token goes to an HTTP header, not to the prompt | Supported. Exercised by `ReferenceHostIT` with a simulated model |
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
- that the connector works with a server on the MCP revision 2026-07-28 (the default of this server, see
  "Choosing the protocol"). The connector documentation links to revision 2025-11-25, and the server is **not**
  dual-era: with the default it refuses a classic `initialize`. Whether the connector speaks 2026-07-28 is **unknown**;
  if it does not, set `REMEDIATION_MCP_PROTOCOL=STREAMABLE`. `ModernProtocolIT` (12 tests) and `StreamableFallbackIT`
  (10 tests) cover the two protocols with the **fake** Keycloak, locally; no real host was tried with either.
- Data exchanged through the connector is retained under Anthropic's standard policy: "The MCP
  connector is not covered by ZDR arrangements" (same page). Bedrock/AgentCore: **not verified**.

To limit the damage if a platform does expose the token, the server accepts it **only** in the
header, requires `aud = remediation-mcp-server`, requires `exp` and an `azp` from an allowlist,
and the realm issues access tokens for 300 s. None of this stops the replay of a leaked token
before it expires (there is no DPoP; support on the connector side is unknown). That residual risk is
accepted for the POC. Recommendation: call the model API from the **backend**, not from the
browser, otherwise the JWT and the API key transit through the browser.

**(c) The backend has its own MCP client.** This is the reading we think is the most plausible: the
token travels *with* the tool call that the model decided, without passing *through* the model. With
Spring AI, the MCP client reads the current user's token on the calling thread
(`McpSyncClient` with `transportContextProvider`) and a `McpSyncHttpClientRequestCustomizer`
writes `Authorization: Bearer <JWT>`. A research PoC ran this with one shared client used with two
different users, and each identity reached the server (a research PoC test, `ClientIT`, kept outside
this repository; see [`docs/API-NOTES.md`](docs/API-NOTES.md), section 10.4). In this repository,
`ReferenceHostIT` (3 tests, green locally; its earlier 2-test version, on the session-based client, was green in run
46263594900) uses a scripted `ChatModel` that emits a `tool_call`, the Spring AI 2.1.0 MCP client speaking the 2026-07-28
revision (`SyncModernMcpToolCallbackProvider`), which adds the Bearer read from a `ThreadLocal` by the `transportContextProvider`, and checks that the
JWT is in the header, and appears neither in the prompts nor in the body of the MCP requests (so not in `_meta`). A negative
control shows that `noOp()` is what keeps a `ToolContext` entry (`tenant`) out: with `defaultConverter()` it does go into the body. Not proven: the
client auto-configuration `spring.ai.mcp.client.streamable-http.connections.<n>.protocol=MODERN` (the client starter is not a dependency of the
module; only the programmatic classes are tested), and any real host. Traps:

- Spring AI copies the whole `ToolContext` into the MCP `_meta` of the `tools/call` request by
  default (verified by a research run). **Never put the token in a `ToolContext`.** Register
  `ToolContextToMcpMetaConverter.noOp()` on the client; `ReferenceHostIT` does so.
- `spring.ai.mcp.client.initialized` defaults to `true`, so the client calls `initialize` at start-up
  without any user and fails against a protected server (401). (This concerns the earlier, session-based client;
  against the default protocol there is no `initialize`.)
- **End of session (only with the `STREAMABLE` fallback).** The client's `DELETE` that closes the MCP session is not sent on the calling thread
  (the `transportContextProvider` is not consulted for it). A host that reads the token from a
  `ThreadLocal` therefore sends that `DELETE` without a token and leaves the session and its stream open.
  The server's graceful shutdown then waits for it, up to `spring.lifecycle.timeout-per-shutdown-phase`
  (30 s); the author saw this in a test run (`tomcat-shutdown ... awaitInactiveOrAborted`). Fix on the
  host side: for the closing request, fall back to the token remembered for the session
  (what `ReferenceHostIT` did with that client). With the default protocol there is no session and no `DELETE`.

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
the MCP transport context or from the tool arguments, and there is no tool that takes one.
`ResourceServerSecurityIT.should_answer_401_when_the_valid_token_is_only_in_the_meta_of_the_request`
checks that a valid token placed only in `_meta` gives 401 (the 27 tests of that class passed in run
46263594900). If a misbehaving host sends a valid header **and** a JWT in an argument, the request is
authenticated and the **MCP SDK itself** would print the whole JSON-RPC message, arguments included, when
`io.modelcontextprotocol` is at DEBUG (observed by the author, `NoTokenLeakIT`; the logger that prints it is
`io.modelcontextprotocol.modern.JsonRpc` with the default protocol, `io.modelcontextprotocol.spec.McpSchema` with `STREAMABLE`). That is why the server
pins that logger and two others at INFO (see the security model below). (The MCP 2026-07-28 header
feature `x-mcp-header` must not be used with a secret either.)

### Running locally

Prerequisites: JDK 25 and, for Keycloak, Docker with Compose v2. Local ports: Keycloak
`127.0.0.1:8180`, the MCP server `8081`, the fake third party (WireMock) `8090`. Ports 8080 and 8089
stay reserved for the agent and its demo.

1. **Start Keycloak (realm `remediation`) and the fake third-party service.**

   ```bash
   cd local/keycloak
   cp .env.example .env           # dummy MCP_CLIENT_SECRET, git-ignored
   docker compose up -d --wait    # Keycloak :8180 and WireMock :8090 (docker-compose.yaml)
   ./smoke.sh                     # optional: password grant and token exchange checks (curl and jq)
   ```

   `.env.example` holds `MCP_CLIENT_SECRET` (mandatory: the realm import replaces `${MCP_CLIENT_SECRET}`
   by it and an unresolved placeholder would silently stay as the secret), `KEYCLOAK_IMAGE`,
   `KEYCLOAK_ADMIN_PASSWORD`, and commented `REMEDIATION_DRY_RUN` and `REMEDIATION_SERVICES`.
   [`local/keycloak/README.md`](local/keycloak/README.md) has the details.

   The only realm file is `local/keycloak/realm/remediation-realm.json`. Compose and the
   Testcontainers tests both read it. Clients: `frontend` (public, PKCE; password grant allowed
   **for tests and local use only**), `remediation-mcp-server` (confidential, standard token
   exchange enabled), `remediation-api` (target of the exchanged token), `other-app` (public; its
   token does **not** carry the server's audience) and `rogue-app` (public; its token **does** carry the
   server's audience but `azp=rogue-app`, so it must be refused). Client roles of
   `remediation-mcp-server`: `viewer`, `operator`. Users (POC passwords, local only): `alice`/`alice`
   is `operator`, `bob`/`bob` is `viewer`.

   The Keycloak image is a Maven/system property, `keycloak.image`, and `KEYCLOAK_IMAGE` for Compose.
   The default is `quay.io/keycloak/keycloak:26.8.2`: Compose pulled it in the jobs
   `keycloak-realm-smoke` and `mcp-server-app-smoke` of run 46263594900, and the job `mcp-server` of that run
   passed no override (the `KEYCLOAK_IMAGE` variable was empty), so Testcontainers used the same default. The
   fallback `docker.io/keycloak/keycloak:26.8.2` exists on Docker Hub and was never tried.

2. **Start the server** (dry-run stays on). Everything except the secret has a local default in
   `application.yaml`, so only `MCP_CLIENT_SECRET` is needed:

   ```bash
   export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64   # or any JDK 25
   ./mvnw -B -f remediation-mcp-server/pom.xml package -DskipTests
   MCP_CLIENT_SECRET=<same value as in local/keycloak/.env> \
     java -jar remediation-mcp-server/target/remediation-mcp-server-0.0.1-SNAPSHOT.jar
   ```

   The author started this jar on JDK 25: without `MCP_CLIENT_SECRET` it refuses to start
   (`remediation.idp.client-secret (MCP_CLIENT_SECRET) must be set`); with it, `/actuator/health` answers `UP`,
   `POST /mcp` without a token answers 401, `/actuator/env` answers 401, and the shutdown is graceful. That
   was done without a Keycloak behind it. The Maven goal `spring-boot:run` was **not** tried.

   The `iss` claim of a token must equal `spring.security.oauth2.resourceserver.jwt.issuer-uri` exactly
   (default `http://localhost:8180/realms/remediation`). A token obtained through `localhost:8180` and a
   server that reaches Keycloak under another host name (a Compose network) would see different issuers.
   That is why the Compose file pins `KC_HOSTNAME=http://localhost:8180`, and why the container uses the
   external issuer for the `iss` check but the internal names for the keys and the token endpoint
   (`KEYCLOAK_JWK_SET_URI`, `KEYCLOAK_TOKEN_URI`). The pinned issuer was seen in run 46263594900:
   `smoke.sh` ("discovery issuer is http://localhost:8180/realms/remediation") and, from inside the container
   setup, `app-smoke.py` (`GET /.well-known/oauth-protected-resource` returned `authorization_servers` equal to
   `['http://localhost:8180/realms/remediation']`).

3. **Get a user token** (password grant, local only):

   ```bash
   TOKEN=$(curl -s -X POST "http://localhost:8180/realms/remediation/protocol/openid-connect/token" \
     -d grant_type=password -d client_id=frontend -d username=alice -d password=alice | jq -r .access_token)
   ```

   `smoke.sh` makes the same request for `alice` and `bob`. In run 46263594900 (37 checks, 0 failed) it found, for alice: `iss` pinned,
   `azp=frontend`, `aud` containing `remediation-mcp-server` and not `remediation-api`, a lifetime of 300 s,
   `jti` present, and `resource_access.remediation-mcp-server.roles == [operator]` (`[viewer]` for bob). Note
   that Keycloak serializes a single `aud` value as a **string**, not as an array. The `typ` of the
   **payload** is `Bearer`; that is not the `typ` of the JOSE header that Spring's `JwtTypeValidator`
   checks (see the limitations).

4. **Call the server with an MCP client that speaks the 2026-07-28 revision** (or, with `REMEDIATION_MCP_PROTOCOL=STREAMABLE`,
   an earlier one) and can set a header, at `http://localhost:8081/mcp` with `Authorization: Bearer $TOKEN`. Without a token the server answers `401` with
   `WWW-Authenticate: Bearer resource_metadata="http://<host>/.well-known/oauth-protected-resource"`
   (RFC 9728). The metadata is served by Spring Security 7.2 itself
   (`OAuth2ProtectedResourceMetadataFilter`): `GET /.well-known/oauth-protected-resource` answers 200 with
   `authorization_servers` equal to the issuer, and `resource` is the **root of the host**, not `/mcp`
   (`ResourceServerSecurityIT`, and the real jar). With `alice`, `restart_service` returns `DRY_RUN` and
   sends nothing. With `bob`, it returns `DENIED`. Set `REMEDIATION_DRY_RUN=false` to let the mutating
   calls reach the fake third party.

5. **Optional: the server in a container**, next to Keycloak and the fake third party:

   ```bash
   cd local/keycloak
   docker compose --profile app up -d --build
   python3 -I app-smoke.py        # real MCP exchange against that container (standard library only)
   ```

   Not run by the author (no Docker). `app-smoke.py` now speaks the 2026-07-28 revision: no `initialize` and no session,
   the `MCP-Protocol-Version`, `Mcp-Method` and `Mcp-Name` headers, a `server/discover` check
   (`supportedVersions` contains `2026-07-28`) and a check that no response carries `Mcp-Session-Id`. The author ran that
   version only against the real jar with a throw-away fake Keycloak and fake third party, in a sandbox: 22 checks passed. Its run
   in CI against the container passed 22 checks, 0 failed, in [run 46275886634](https://github.com/McKratt/execution-agent/actions/runs/46275886634) (commit be9d9bc): the same checks as below on the
   default protocol, plus `server/discover` and the absence of `Mcp-Session-Id`. For reference, the **previous** version of the script,
   with the then-default `STREAMABLE` protocol, ran in the CI job `mcp-server-app-smoke` of run 46263594900 (21 checks, 0 failed):
   health `UP`; `POST /mcp` without a token 401 with `resource_metadata`; the protected resource metadata 200; the tokens of
   `other-app` and of `rogue-app` (right audience, wrong `azp`) 401; for alice, `initialize`, `tools/list` (four tools),
   `get_service_status` (`DONE`, `RUNNING`, 3 replicas for `shop-api`), `restart_service` (`DRY_RUN`), an unmanaged service
   (`UNKNOWN_SERVICE`); for bob, a read (`DONE`) and a restart (`DENIED`); no JWT-like string and no client secret in any
   response. That script proposed `2025-06-18` in `initialize` and the server answered `2025-06-18`.

### Configuration reference (`remediation-mcp-server/src/main/resources/application.yaml`)

All configuration is YAML. The environment variables below are the placeholders used in it.
`MCP_CLIENT_SECRET` is the only value without a default: the server refuses to start without it.

| Property | Environment variable | Default | Description |
|---|---|---|---|
| `remediation.dry-run` | `REMEDIATION_DRY_RUN` | `true` | Mutating calls are not sent to the third party. Never a tool parameter |
| `remediation.services` | `REMEDIATION_SERVICES` (comma-separated) | `shop-api,billing-api` | Allowlist of service names. An empty list or an invalid name stops the start-up |
| `remediation.max-replicas` | none | `10` | Upper bound of `scale_service.replicas` (lower bound is 1) |
| `remediation.cooldown` | none | `PT1M` | Minimum delay between two identical write requests of the same (`sub`, action, service) |
| `remediation.rate-limit.max-calls` | none | `20` | Calls allowed per `sub` in the window; refusals count |
| `remediation.rate-limit.window` | none | `PT1M` | Sliding window of the rate limit |
| `remediation.idp.token-uri` | `KEYCLOAK_TOKEN_URI` | `http://127.0.0.1:8180/realms/remediation/protocol/openid-connect/token` | Keycloak token endpoint used for the exchange |
| `remediation.idp.client-id` | none | `remediation-mcp-server` | Confidential client that performs the exchange |
| `remediation.idp.client-secret` | `MCP_CLIENT_SECRET` | **none, required** | Secret of that client. Never logged (masked in `toString()`) |
| `remediation.idp.target-audience` | none | `remediation-api` | The only audience requested at the exchange |
| `remediation.idp.authorized-parties` | none | `[frontend]` | Allowed `azp` values of the incoming token |
| `remediation.idp.connect-timeout` / `read-timeout` | none | `PT2S` / `PT5S` | Timeouts of the exchange call |
| `remediation.target.base-url` | `REMEDIATION_TARGET_BASE_URL` | `http://127.0.0.1:8090` | Base URL of the third-party service. Never given by the model |
| `remediation.target.connect-timeout` / `read-timeout` | none | `PT2S` / `PT5S` | Timeouts of the third-party calls |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `KEYCLOAK_ISSUER_URI` | `http://localhost:8180/realms/remediation` | Expected `iss` (strict equality) |
| `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` | `KEYCLOAK_JWK_SET_URI` | empty | Where the signing keys are fetched. Empty: OIDC discovery from the issuer |
| `spring.security.oauth2.resourceserver.jwt.audiences` | none | `remediation-mcp-server` | Expected `aud` (at least one match) |
| `spring.ai.mcp.server.protocol` | `REMEDIATION_MCP_PROTOCOL` | `MODERN` | Revision 2026-07-28, no session. `STREAMABLE` selects the earlier protocol with sessions (host of an earlier revision). Not dual-era: see "Choosing the protocol" |
| `spring.ai.mcp.server.type` | none | `SYNC` | Pinned: the tools run on the request thread, where the security context is available |
| `spring.ai.mcp.server.modern.mcp-endpoint` / `streamable-http.mcp-endpoint` | none | `/mcp` | MCP endpoint (the settings of the protocol not in use are ignored by Spring AI) |
| `spring.ai.mcp.server.modern.subscriptions` | none | `false` | No server-to-client `subscriptions/listen` stream (Spring AI's default is `true`): the server never notifies a change, and an open stream would hold the graceful shutdown |
| `spring.ai.mcp.server.modern.max-request-size` | none | `64KB` | Larger request bodies get 413 (Spring AI's default is 16 MB) |
| `spring.ai.mcp.server.tool-callback-converter` | none | `false` | Do not publish other Spring AI tool beans as MCP tools (there are none) |
| `logging.level.io.modelcontextprotocol` / `org.springframework.ai.mcp` / `org.springframework.web.client` | none | `INFO` | **Pinned on purpose. Never lower them**: see the security model |
| `management.endpoints.web.exposure.include` | none | `health` | Only the health endpoint |
| `server.port` | `SERVER_PORT` | `8081` | |
| `server.shutdown` | none | `graceful` | `spring.lifecycle.timeout-per-shutdown-phase` is `30s` |

Two values are constants in code, not properties, and apply **only to the `STREAMABLE` fallback** (the default protocol
has no session): an idle MCP session is dropped after 15 minutes, and the number of open sessions is capped at
**1000 for the whole server** (not per user). The MODERN request-state key (`request-state-secret`) is not set, so each
instance uses a random one; that is acceptable here because the multi-round-trip feature it protects is not used and there is one instance.

The incoming JWT is validated for its signature (JWKS), `iss`, `aud`, a **mandatory** `exp` and
`azp`. The mandatory `exp` and the `azp` allowlist need code: by default Spring Security accepts a JWT that
has no `exp` (`JwtTimestampValidator.allowEmptyExpiryClaim` is `true`). The author removed the two
validator beans and `ResourceServerSecurityIT` went from 27 passing tests to 3 failures (`exp` missing,
`azp` outside the allowlist, `azp` missing, each accepted); with the beans restored, 27 of 27.

### Security model of the server

Details, threats and limits are in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#8-remediation-mcp-server).

1. **Authentication is in front of everything.** No valid, audience-restricted JWT, no tool call.
2. **Two different tokens.** The incoming token (T1) is never sent to the third party. The server asks
   Keycloak for a token T2 whose `aud` is exactly `remediation-api` (RFC 8693, standard token
   exchange V2), with a small hand-written client (`KeycloakTokenExchanger`) and not Spring Security's
   token-exchange client: with that client the logger `org.springframework.web.client` printed the form,
   `subject_token` included, at DEBUG, and `NoTokenLeakIT` failed (observed by the author). The MCP
   specification forbids the passthrough: "The MCP server MUST NOT pass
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
   `downscope-assertion-grant-enforcer` is **not done**: it is not in the realm.
5. **Rights come from roles, in the domain.** `operator` reads and writes, `viewer` reads, anything else
   is `DENIED`. The role is read from `resource_access.remediation-mcp-server.roles` of the JWT. That
   location is confirmed on a real Keycloak 26.8.2: `RealmTokenExchangeIT` (9 of 9) passed in run 46263594900,
   alice as `operator` worked and bob as `viewer` was `DENIED` in `RemediationWithKeycloakIT` (7 of 7), and
   `smoke.sh` checks the claim. The **exchanged** token T2 has no roles (`resource_access` is absent,
   checked by `smoke.sh`): the third party can only authorize on `aud` and `sub`, so the role check
   rests on this server.
6. **Bounded and audited.** Allowlist, `replicas` bounds, per-(`sub`, action, service) cooldown, per-`sub`
   rate limit, dry-run by default, timeouts, no redirects on the outgoing clients, and a structured
   audit event (timestamp, `sub`, `azp`, `jti` if present, action, service, validated parameters,
   decision, downstream status and, for a failed downstream call, a closed failure reason and HTTP status).
   **The audit never contains a token, a secret or a downstream body.**
7. **No token in logs.** `NoTokenLeakIT` runs calls that succeed, fail and are refused, and five invalid
   tokens, with DEBUG on the Spring Security, web client, Spring AI MCP, MCP SDK and JDK HTTP client loggers,
   and asserts that neither token nor client secret appears. It found, and the server now avoids, two leaks:
   Spring's token-exchange client at DEBUG (see 2), and the MCP SDK, which at DEBUG prints every received
   JSON-RPC message with its arguments. Hence `application.yaml` pins `io.modelcontextprotocol`,
   `org.springframework.ai.mcp` and `org.springframework.web.client` at INFO, and
   `NoTokenLeakAtDefaultLevelsIT` shows no occurrence at the default levels, even with a JWT smuggled into an
   argument. **Never lower these loggers in production.** The logger `jdk.httpclient` is not enough to print
   the JDK client's headers (that is the system property `-Djdk.httpclient.HttpClient.log`, **never enable
   it**); the test does not prove anything about that channel. The CI job `mcp-server` also greps the test
   output files for a JWT; locally, over 27 files, the author found no match. WireMock's own request log
   (tokens included) is switched off for the tests by `logback-test.xml`; found by that grep.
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

Results of the author's last local run (JDK 25, no Docker, default protocol MODERN): 131 unit tests and 110
integration tests, 0 failures, 16 skipped (below). The grep for a JWT-like string over its 28 test-output files found
nothing. In CI at the earlier commit 1f1e94d (run 46263594900, with Docker, protocol `STREAMABLE` then): 131 and 90, 0 skipped. From the repository root, Maven finds the wrapper's `.mvn` directory with
`-f`: the job `mcp-server` of run 46263594900 ran exactly this command.

- `*Test` classes (Surefire) cover the domain (`ServiceName`, `Caller`, `RemediationPolicy`), the application
  services (cooldown and rate limit with an injected `Clock`), the outgoing adapter (no security context, wrong
  `sub`, exchange refused, I/O failure, third-party status, no HTTP call when failing closed) and the ArchUnit rules (20 tests in `ArchitectureTest` in run 46263594900;
  among them: the token never enters `domain` or `application`, no `client_credentials`, no OAuth2 request
  interceptor, `RestClient` only from the injected builder).
- `*IT` classes (Failsafe, `@SpringBootTest`) use WireMock for a fake Keycloak (JWKS and `/token`) and for the
  fake third party, with RS256 JWTs signed in the test. `ResourceServerSecurityIT` is the audience matrix (the
  correct token is accepted; missing `aud`, `aud=other`, the downstream token replayed, `azp` outside the
  allowlist, wrong `iss`, no `exp`, expired, another key, `alg` none or HS256, token in the query string, in a
  form body or only in `_meta` are refused). `RemediationFlowIT`, `RemediationLiveIT` and `TokenExchangeFailureIT`
  prove that the incoming token never reaches the third party (the third party's header equals the fake
  `/token` answer and no request carries T1), the exchange form (no `scope`, Basic authentication, `audience`),
  zero third-party request when the exchange fails (9 variants), dry-run, a 302 not followed (also towards
  another host) and, between two calls of the same client, a token that changes. These run on the default protocol.
  `ModernProtocolIT` (12 tests) proves the default with no property set (the modern transport bean is present, the
  session-based one absent; a real mutation of the default to `STREAMABLE` turned `ModernProtocolIT`, `RemediationFlowIT` and
  `ResourceServerSecurityIT` red), `server/discover` (`supportedVersions == ["2026-07-28"]`, 401 without a token, 200 with one), the 27-case
  audience matrix replayed through `server/discover`, no `Mcp-Session-Id` and no `initialize`, the refusal of a classic `initialize`,
  the header and `_meta` errors, and the 413. `StreamableFallbackIT` (10 tests) replays the essentials on `STREAMABLE`: 401, audience, a
  tool, bob `DENIED`, a session reused with bob's token (one `initialize`), and a 2026-07-28 client failing against it.
  `ReferenceHostIT` (3), `NoTokenLeakIT`, `NoTokenLeakAtDefaultLevelsIT`, `StartupIT` and `FirstRequestWithBodyIT` cover the rest.
- Two classes run against a **real Keycloak** (Testcontainers 2.0.5 and `testcontainers-keycloak` 4.4.1):
  `RealmTokenExchangeIT` (no Spring: password grant, direct exchange, assertions on the claims, now 9 tests
  including `rogue-app`) and `RemediationWithKeycloakIT` (end to end, now 7 tests). They need Docker. Without
  Docker they are **skipped with an explicit message**, unless `-Drequire.docker=true` is set, in which case they
  **fail** (the author checked both: 14 skipped then, 2 errors "No Docker daemon is available ... REQUIRED").
  CI sets that property. In run 46263594900 (commit 1f1e94d, protocol `STREAMABLE` then) both ran against a real Keycloak 26.8.2 with
  nothing skipped (9 of 9 and 7 of 7), and the CI step that reads their reports (`tests > 0`, `skipped = failures = errors = 0`)
  was green. They have since been rewritten for the default protocol (a modern client, which connects lazily, so the first
  request is the 401 case); they cannot run locally (no Docker), and in [run 46275886634](https://github.com/McKratt/execution-agent/actions/runs/46275886634) (commit be9d9bc, protocol `MODERN`) they ran with
  nothing skipped: 9 of 9 and 7 of 7.
- Test output goes to files (`target/*-reports/*-output.txt`), which CI scans for JWTs.

### CI

`.github/workflows/ci.yml` keeps the agent's jobs `build` and `docker` unchanged and adds four jobs:

| Job | What it does |
|---|---|
| `mcp-server` ("MCP server - build and test (Java 25, real Keycloak)") | `./mvnw -B -f remediation-mcp-server/pom.xml verify -Drequire.docker=true`; checks that both Keycloak test classes ran (`tests > 0`, skipped, failures and errors all `0`); greps the test output for a JWT; on failure, prints diagnostics with tokens scrubbed; uploads the reports |
| `mcp-server-docker` | Builds the module's image from `remediation-mcp-server/Dockerfile` (no push), after `mcp-server` |
| `keycloak-realm-smoke` | Starts Keycloak and the fake third party with Compose and runs `local/keycloak/smoke.sh` |
| `mcp-server-app-smoke` | Starts the Compose profile `app` (the server in a container) and runs `local/keycloak/app-smoke.py` |

Run 46263594900 (commit 1f1e94d): all four jobs above green, and the agent's `build` and `docker` jobs green too.
In `mcp-server` the steps "Check that the Keycloak ITs ran" (`RealmTokenExchangeIT` 9 tests, `RemediationWithKeycloakIT`
7 tests, none skipped, no failure or error) and "Check that no JWT appears in test output" (27 output files
scanned, no match) passed. Earlier runs failed for real reasons, kept in
[`docs/API-NOTES.md`](docs/API-NOTES.md#107-ci-runs-and-what-they-showed): 46259739625 (a test of the work in
progress), 46261616816 (HTTP/1.1, below) and 46263139257 (a realm description of 275 characters over Keycloak's
255-character column limit, so Keycloak did not start). The latest run, [run 46275886634](https://github.com/McKratt/execution-agent/actions/runs/46275886634) (commit be9d9bc, the revision-2026-07-28 default),
had all six jobs green; its figures are at the top of this section. It is the only run on that protocol.

### Limitations specific to this server

The list with sources is in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md#88-known-limitations).
In short:

- **Same realm assumption (H3).** The user's token must come from the same Keycloak realm.
  Standard token exchange V2 supports internal-to-internal exchange only. A third party with its
  own identity provider needs the JWT authorization grant or identity brokering, which this POC
  does not implement.
- **Hosts of an earlier MCP revision are refused by default.** The default protocol, the revision 2026-07-28 (Spring AI
  `protocol: MODERN`), is not dual-era: a classic `initialize` gets HTTP 400 / `-32022`. Whether a real host speaks 2026-07-28 is
  **not known** (the Anthropic connector documentation links to 2025-11-25; compatibility **not verified**). Such a host needs
  `REMEDIATION_MCP_PROTOCOL=STREAMABLE`. Not proven: any real host, `Origin` validation, and the client auto-configuration for the
  2026-07-28 revision. (The real-Keycloak tests and the container smoke on the default protocol passed in CI, run 46275886634.)
- **Spring AI 2.1.0 modern transport does not restart.** `ModernTransportLifecycle.stop()` sets `closing=true` and `start()` never
  resets it: after a stop/start of the application context (for example a container pause and restore), the server answers
  HTTP 503 for good. Found through test-context caching, where Spring Framework pauses a cached context (stack read by the author);
  worked around in the tests with `spring.test.context.cache.pause=never`. Not fixed in this application, and to be reported upstream.
- **Platform behaviour is unverified** (header, invisibility to the model, logging, retention, MCP revision
  2026-07-28), as described above. The Anthropic connector is not covered by ZDR; OpenAI and Bedrock are not
  verified.
- **A leaked token is replayable until it expires** (300 s in the realm): there is no DPoP or other
  sender-constrained token. Revoking the subject token does not revoke an exchanged token.
- **Downscoping is not done.** The Keycloak client policy `downscope-assertion-grant-enforcer` is not in the
  realm. The measures in place are the absence of a `scope` parameter, `fullScopeAllowed=false` and no
  optional scope.
- **`Origin` validation (DNS rebinding) is not done.** The risk is low because the server uses a Bearer
  header and no cookie.
- **Sessions: a global cap (`STREAMABLE` fallback only).** The default protocol has no session. With the fallback, the cap of 1000 MCP sessions is for the whole server. One authenticated user
  could open many and block others; the rate limit counts `tools/call` only, not `initialize`.
- **The cooldown is consumed even when the downstream call fails.** After a transient failure, the same user
  cannot repeat the same write on the same service for `remediation.cooldown`.
- **The exchanged token has no roles**, so the third party can only authorize on `aud` and `sub`.
- **No token cache.** Every call costs one exchange and one downstream call; a bounded cache is a
  possible evolution.
- **State is in memory** (cooldown, rate limit, and MCP sessions with the fallback): single replica.
- **Host-side session close** with a `ThreadLocal` token (see reading (c); `STREAMABLE` fallback only): the session stays open and the
  graceful shutdown waits up to 30 s.
- **Loggers pinned at INFO.** At DEBUG, `io.modelcontextprotocol.modern.JsonRpc` (default protocol) and `io.modelcontextprotocol.spec.McpSchema` (fallback) print a JWT passed in a tool argument. Lowering `io.modelcontextprotocol`, `org.springframework.ai.mcp` or
  `org.springframework.web.client`, or enabling `-Djdk.httpclient.HttpClient.log`, can print tokens.
- **HTTP/1.1 is forced on both outgoing clients (third party and Keycloak).** The JDK HTTP client first tries an
  h2c upgrade on a cleartext connection. In run 46261616816 (commit 51bc774), `scale_service` failed with
  `UPSTREAM_UNAVAILABLE` against WireMock: a POST **with a body** as the first request on a fresh connection is
  rejected (`Received RST_STREAM: Protocol error`). The author reproduced it in isolation (167 and 175 failures out of 200
  with the default client; 0 of 200 with HTTP/1.1 or when a request without a body opens the connection first)
  and in the server's own path (`FirstRequestWithBodyIT`, red before the fix, green after; green in CI in run
  46263594900, where `RemediationWithKeycloakIT` also passed 7 of 7). The local run had been
  green because an earlier request without a body had always opened the connection: **the order of the
  tests hid it**. It is the behaviour already noted for WireMock in the project's testing guidance
  (wiremock issues #2637 and #3577, cited there, not re-read here). Whether a real, non-WireMock third party would
  suffer from it is **not established**; HTTP/1.1 makes the question moot.
- **The MCP revision 2026-07-28 and the Anthropic connector** are not known to work together (compatibility is **unknown**);
  the default protocol is tested here with a fake Keycloak, with the real-Keycloak classes and with the container in CI, but never with a real host.
- **Keycloak has no LTS**; only the latest minor version receives fixes.
- **The `typ` header of Keycloak access tokens** (the JOSE header, which Spring's `JwtTypeValidator` accepts if it is
  `JWT` or absent): `RealmTokenExchangeIT` asserts exactly that on a real token and passed in runs 46261616816 and 46263594900, so
  real tokens are accepted by this check. The test does not record which of the two values Keycloak uses.
  (Not to be confused with the `typ=Bearer` claim in the token payload.)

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
