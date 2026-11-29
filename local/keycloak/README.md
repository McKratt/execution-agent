# Local Keycloak for the remediation MCP server (POC)

Keycloak 26.8.2 with the `remediation` realm, plus a fake third-party service (WireMock) and,
optionally, the MCP server itself. **POC / local / test use only**: HTTP, dev-mode Keycloak, password
grant enabled, well-known test passwords.

> **Status.** Everything here was **written and statically checked, not executed against Keycloak**:
> the authoring sandbox has no Docker daemon, and starting a Keycloak distribution locally was
> refused by the session's permission classifier (not worked around). The first run of the CI job
> `keycloak-realm-smoke` (and of the Testcontainers ITs of the module) is the first real test of
> the realm. See [Not verified at runtime](#not-verified-at-runtime).

## Start

```bash
cd local/keycloak
cp .env.example .env                 # dummy MCP_CLIENT_SECRET, git-ignored
docker compose up -d --wait          # Keycloak + fake third party
./smoke.sh                           # needs curl and jq; exits 1 on any failed check
docker compose --profile app up -d --build   # optional: the MCP server container too
python3 -I app-smoke.py              # real MCP exchange against that container (stdlib only)
docker compose down -v               # stop; -v is required after editing the realm file
```

The realm file is imported once, at the first start (an existing realm is never overwritten).
`MCP_CLIENT_SECRET` is mandatory: the import replaces `${MCP_CLIENT_SECRET}` by the environment
variable, and an unresolved placeholder would silently stay as the literal secret.

Image: `quay.io/keycloak/keycloak:26.8.2` by default (the documented source; its availability could
not be tested from the authoring sandbox, quay.io returned 403). Fallback, same tag on Docker Hub
(tag seen there): `KEYCLOAK_IMAGE=docker.io/keycloak/keycloak:26.8.2` in `.env`.

| What | Where |
|---|---|
| Keycloak (realm `remediation`) | http://localhost:8180/realms/remediation (admin console: user `admin`, password `KEYCLOAK_ADMIN_PASSWORD`, default `admin`) |
| Fake third party (WireMock 3.13.2) | http://localhost:8090 (admin API `/__admin`) |
| MCP server (profile `app`) | http://localhost:8081, endpoint `/mcp`; protocol `REMEDIATION_MCP_PROTOCOL` = `MODERN` (default, MCP 2026-07-28) or `STREAMABLE` (fallback, 2025 era; `app-smoke.py` only speaks MODERN) |

All ports are bound to 127.0.0.1. 8080 and 8089 belong to the monitoring agent and its demo.

## Realm `remediation`

Single canonical file: [`realm/remediation-realm.json`](realm/remediation-realm.json), used by
compose and by the Testcontainers ITs (`../local/keycloak/realm/remediation-realm.json` from the
module). Access tokens last 300 s.

| Client | Type | Role in the flow |
|---|---|---|
| `frontend` | public, PKCE S256; **password grant on: tests/local only** | gets the user's token: `aud` contains `remediation-mcp-server`, roles in `resource_access.remediation-mcp-server.roles` |
| `remediation-mcp-server` | confidential, secret `${MCP_CLIENT_SECRET}`, `standard.token.exchange.enabled=true`, no service account, no flow | exchanges the user's token for one with `aud == ["remediation-api"]` |
| `remediation-api` | confidential, no flow | only exists so that its `client_id` is a valid `audience` value |
| `other-app` | public, password grant on (**tests only**) | negative tests: its token has no `remediation-mcp-server` audience |
| `rogue-app` | public, password grant on (**tests only**), audience mapper for `remediation-mcp-server` | negative tests: its token HAS the server audience but `azp=rogue-app`, outside `remediation.idp.authorized-parties` (`[frontend]`), so the server must answer 401 |

Client roles of `remediation-mcp-server`: `viewer`, `operator` (what each may do is decided by the
module's `RemediationPolicy`, not here). `fullScopeAllowed=false` on every client; the only role
scope mapping is `frontend` to `viewer` and `operator`; no optional client scope anywhere.

| Test user (POC) | Password | Client role |
|---|---|---|
| `alice` | `alice` | `operator` |
| `bob` | `bob` | `viewer` |

Deliberately **not** in the initial import: the client policy `downscope-assertion-grant-enforcer`
(stage 2 of the contract, because its import JSON is not proven). Meanwhile the exchange stays safe
by construction: the MCP server never sends `scope`, the realm has no optional scope, and
`smoke.sh` checks that an audience that was not granted is refused.

### Issuer and host names

A token fetched from the host (`localhost:8180`) and a request from inside the compose network
(`keycloak:8080`) would carry different `iss` values with dynamic host names. `KC_HOSTNAME=http://localhost:8180`
pins the frontend URL, so `iss` is always `http://localhost:8180/realms/remediation`. The MCP server
container therefore uses `KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/remediation` (compared with
the claim, never fetched) and fetches keys and exchanges tokens at `http://keycloak:8080/...`
(`KEYCLOAK_JWK_SET_URI`, `KEYCLOAK_TOKEN_URI`). `smoke.sh` checks the issuer in the discovery document.
For Testcontainers (random host port, no `KC_HOSTNAME`): get and exchange tokens through the same
base URL, and use that URL as the expected issuer.

## Fake third party

Stubs in [`../remediation-api/mappings`](../remediation-api/mappings) (contract: `GET /services/{name}/status`
returns `{"state","replicas"}`; `POST .../restart`, `.../cache/clear`, `.../scale {"replicas":N}` return 202).
`shop-api` is `RUNNING` with 3 replicas, `billing-api` is `DEGRADED` with 1; every other service is a 404.
Every route requires an `Authorization: Bearer <token of 20+ characters>` header, else 401; the token is
**not** validated. These stubs are for the compose demo only; the ITs of the module bring their own.

## Checks

| Command | What it proves | Ran in the authoring sandbox |
|---|---|---|
| `python3 -I validate-realm.py` | JSON valid; every role, client, scope mapping and audience mapper referenced exists; security invariants (full scope off, no optional scope, 300 s, secret by placeholder, only `${MCP_CLIENT_SECRET}`); stub regexes | yes |
| `docker compose config` | the compose file parses and interpolates | yes |
| `shellcheck smoke.sh`, `bash -n` | script syntax and common bugs | yes |
| `smoke.sh` against a **mock** HTTP server | the script's own mechanics (curl, jq, JWT decoding), not Keycloak | yes (34 checks passed, mock deleted) |
| `smoke.sh` against Keycloak | realm import, claims, token exchange | **no here; green in CI (job `keycloak-realm-smoke`, run 46261616816, reported by the coordinator)** |
| `python3 -I app-smoke.py` (profile `app`) against the container | image starts, issuer pinning across host names, 401 + `resource_metadata`, protected-resource metadata, MCP revision 2026-07-28 exchange (`server/discover` declares 2026-07-28, no `Mcp-Session-Id`, `get_service_status` DONE, viewer DENIED, other-app and rogue-app 401), no JWT or secret in any response | against the REAL jar (`java -jar`, MODERN) with a throwaway fake Keycloak (really signed RS256 tokens) and fake third party: 22 checks passed; the container and the real Keycloak are only exercised by the CI job `mcp-server-app-smoke` |

## Not verified at runtime

- That the realm imports without error (client scopes `basic`, `acr`, `roles` exist by default; a missing one is only a warning in the source).
- That alice's token has `resource_access.remediation-mcp-server.roles` and the audience, that the exchange returns `aud == ["remediation-api"]`, the `typ` value, `jti`, and whether `aud` is a string or an array (`core/src/main/java/org/keycloak/json/StringOrArraySerializer.java` writes a single audience as a plain string; `smoke.sh` normalises it and prints the JSON type).
- The compose health check (plain bash on port 9000, no `curl` in the image), `KC_HOSTNAME` with a request addressed to `keycloak:8080`, and the `quay.io` tag.
- That quay.io and Docker Hub images behave the same.
- The WireMock stubs (running a WireMock jar locally was also refused; the regexes are only compiled by `validate-realm.py`).
- The Dockerfile build (`hadolint` is clean, nothing was built).

## Sources of the realm attributes

All from the Keycloak repository at tag `26.8.2` (commit `e514445f9dcdabc5bdcf67cab56c1e49655de067`,
https://github.com/keycloak/keycloak/tree/26.8.2), read in a local clone:

| Realm element | Source file |
|---|---|
| client attribute `standard.token.exchange.enabled`, `pkce.code.challenge.method` | `server-spi-private/src/main/java/org/keycloak/protocol/oidc/OIDCConfigAttributes.java` (lines 64, 95) |
| default `false`, read by `isStandardTokenExchangeEnabled` | `services/src/main/java/org/keycloak/protocol/oidc/OIDCAdvancedConfigWrapper.java` |
| conditions of the standard exchange (confidential requester, requester in the subject token's `aud`, `audience` must be an existing enabled client, `exp` capped to the subject's, no `scope` needed, refusal of an unavailable audience) | `services/src/main/java/org/keycloak/protocol/oidc/tokenexchange/StandardTokenExchangeProvider.java`, `AbstractTokenExchangeProvider.java` |
| `aud` filtered to the requested audience, and `resource_access` of other clients removed from the exchanged token (hence no `roles` scope on `remediation-mcp-server`) | `services/.../protocol/oidc/TokenManager.java` (`restrictRequestedAudience`, `transformAccessToken`) |
| audience mapper `oidc-audience-mapper`, keys `included.client.audience`, `access.token.claim`, `id.token.claim`, `introspection.token.claim` | `services/.../protocol/oidc/mappers/AudienceProtocolMapper.java`, `OIDCAttributeMapperHelper.java` |
| `roles` scope content (client roles mapper to `resource_access.${client_id}.roles`, audience resolve mapper) and `basic` scope (`sub`) | `services/.../protocol/oidc/OIDCLoginProtocolFactory.java` (`addRolesClientScope`, `addBasicClientScope`); test realm `testsuite/integration-arquillian/tests/base/src/test/resources/token-exchange/testrealm-token-exchange-v2.json` |
| default client scopes created when the realm has no `clientScopes` section; unknown scope names ignored with a warning | `services/.../services/managers/RealmManager.java` (`isCreateDefaultClientScopes`), `server-spi-private/.../models/utils/RepresentationToModel.java` (`addClientScopeToClient`, `updateClientScopes`) |
| `clientScopeMappings` format (key = client that owns the roles, `client` = receiving client), `users[].clientRoles`, users imported only if `enabled` | `model/storage-private/.../storage/datastore/DefaultExportImportManager.java` (`createClientScopeMappings`, `createUser`); same test realm |
| `${VAR}` placeholders replaced from environment variables only for the startup import, unresolved ones left literally | `services/.../exportimport/ExportImportManager.java` (`setReplacePlaceholders(true)`), `model/storage-services/.../exportimport/AbstractFileBasedImportProvider.java`, `common/.../util/StringPropertyReplacer.java`; docs `docs/guides/server/importExport.adoc` |
| `<realm>-realm.json` file name, `data/import` directory, `--import-realm` | `docs/guides/server/importExport.adoc`, `containers.adoc` |
| `iss` = frontend URL, pinned by `--hostname <URL>`; backchannel dynamic off by default | `server-spi/.../models/KeycloakContext.java` (javadoc of `getUri(UrlType)`), `services/.../DefaultKeycloakContext.java`, `docs/guides/server/hostname.adoc` |
| `KC_HEALTH_ENABLED`, management port 9000, `http-management-scheme=http` | `docs/guides/server/management-interface.adoc`, `quarkus/config-api/src/main/java/org/keycloak/config/ManagementOptions.java` |
| the Keycloak image is `ubi9-micro` based with `kc.sh` (bash), no curl | `quarkus/container/Dockerfile` |
| WireMock tag `3.13.2` is the latest stable | Docker Hub API `hub.docker.com/v2/repositories/wiremock/wiremock/tags` and Maven Central `org/wiremock/wiremock/maven-metadata.xml` (4.0.0-beta.44 is a beta), checked 2026-11-29 |

## For the module's tests

- A Testcontainers `KeycloakContainer` must pass `withEnv("MCP_CLIENT_SECRET", ...)`: without it the secret stays the literal placeholder.
- `aud` may be a JSON string (single value) or an array: normalise before comparing.
- Do not expect `resource_access` in the exchanged token.
