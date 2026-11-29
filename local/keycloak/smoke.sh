#!/usr/bin/env bash
# Smoke test of the "remediation" realm against a running Keycloak (docker compose, see README.md).
#
#   cd local/keycloak && docker compose up -d --wait && ./smoke.sh
#
# What it checks (claims only, no signature check: the MCP server and its ITs validate signatures):
#   1. alice (operator) and bob (viewer): password grant on "frontend" gives a token with
#      aud contains remediation-mcp-server, the expected client roles, the pinned issuer, 300 s lifetime.
#   2. token of "other-app" (negative case) has NO remediation-mcp-server audience; token of
#      "rogue-app" HAS it but azp=rogue-app (the MCP server must refuse it: see app-smoke.py).
#   3. standard token exchange (RFC 8693) by the confidential client "remediation-mcp-server",
#      WITHOUT any "scope" parameter: aud is exactly ["remediation-api"], same sub, azp is
#      remediation-mcp-server, exp not after the subject token's exp.
#   4. three refusals: other-app's token, a wrong client secret, an audience that was not asked for.
#
# Tokens and secrets are never printed (only selected claims and "<N chars>"), and they never
# appear on a command line (temporary files, 0700, removed on exit; curl reads credentials on stdin).
#
# Environment: KEYCLOAK_URL (default http://localhost:8180), MCP_CLIENT_SECRET (or .env next to
# this script), WAIT_SECONDS (default 180).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
KEYCLOAK_URL="${KEYCLOAK_URL:-http://localhost:8180}"
REALM="remediation"
ISSUER="${KEYCLOAK_URL}/realms/${REALM}"
TOKEN_URL="${ISSUER}/protocol/openid-connect/token"
WAIT_SECONDS="${WAIT_SECONDS:-180}"
MCP_CLIENT_ID="remediation-mcp-server"
TARGET_AUDIENCE="remediation-api"
TOKEN_TYPE_ACCESS="urn:ietf:params:oauth:token-type:access_token"
GRANT_EXCHANGE="urn:ietf:params:oauth:grant-type:token-exchange"

command -v curl >/dev/null || { echo "curl is required" >&2; exit 2; }
command -v jq >/dev/null || { echo "jq is required" >&2; exit 2; }

# The client secret comes from the environment, else from the .env of docker compose.
if [[ -z "${MCP_CLIENT_SECRET:-}" && -f "${SCRIPT_DIR}/.env" ]]; then
  MCP_CLIENT_SECRET="$(sed -n 's/^MCP_CLIENT_SECRET=//p' "${SCRIPT_DIR}/.env" | tail -n 1)"
fi
if [[ -z "${MCP_CLIENT_SECRET:-}" ]]; then
  echo "MCP_CLIENT_SECRET is not set (environment or ${SCRIPT_DIR}/.env)" >&2
  exit 2
fi

umask 077
WORK="$(mktemp -d)"
trap 'rm -rf "${WORK}"' EXIT

PASS=0
FAIL=0
ok() { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
ko() { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; }
info() { printf '  info  %s\n' "$1"; }
section() { printf '\n== %s\n' "$1"; }

# expect <description> <jq filter> <json>: the filter must evaluate to true.
expect() {
  if jq -e "$2" <<<"$3" >/dev/null 2>&1; then ok "$1"; else ko "$1"; fi
}

# http <output file> <curl args...>: prints the HTTP status ("000" when the connection failed).
http() {
  local out="$1"
  shift
  curl -sS --max-time 30 -o "${out}" -w '%{http_code}' "$@" 2>/dev/null || true
}

# Escapes a value for a double-quoted curl config string.
cfg_escape() {
  local s="${1//\\/\\\\}"
  printf '%s' "${s//\"/\\\"}"
}

# jwt_claims <jwt>: decoded payload as JSON (no signature verification).
jwt_claims() {
  local seg
  seg="$(cut -d. -f2 <<<"$1" | tr '_-' '/+')"
  case $(( ${#seg} % 4 )) in
    2) seg+='==' ;;
    3) seg+='=' ;;
  esac
  base64 -d <<<"${seg}" 2>/dev/null || true
}

# password_grant <client_id> <user> <password> <name>: stores the access token in ${WORK}/<name>.jwt
# and returns 0 on HTTP 200 with an access token.
password_grant() {
  local client="$1" user="$2" pass="$3" name="$4" code
  code="$(http "${WORK}/${name}.json" -X POST "${TOKEN_URL}" \
    --data-urlencode "grant_type=password" --data-urlencode "client_id=${client}" \
    --data-urlencode "username=${user}" --data-urlencode "password=${pass}")"
  if [[ "${code}" != "200" ]]; then
    info "password grant ${user}@${client}: HTTP ${code} $(jq -r '[.error, .error_description] | map(select(. != null)) | join(": ")' "${WORK}/${name}.json" 2>/dev/null || true)"
    return 1
  fi
  jq -r '.access_token // empty' "${WORK}/${name}.json" >"${WORK}/${name}.jwt"
  [[ -s "${WORK}/${name}.jwt" ]]
}

# exchange <client_id> <client_secret> <subject token file> <audience> <name>: prints the HTTP status.
# No "scope" parameter on purpose. Client authentication: HTTP Basic (credentials read from stdin).
exchange() {
  local id="$1" secret="$2" subject_file="$3" audience="$4" name="$5"
  printf 'user = "%s:%s"\n' "$(cfg_escape "${id}")" "$(cfg_escape "${secret}")" |
    http "${WORK}/${name}.json" -K - -X POST "${TOKEN_URL}" -H 'Accept: application/json' \
      --data-urlencode "grant_type=${GRANT_EXCHANGE}" \
      --data-urlencode "subject_token@${subject_file}" \
      --data-urlencode "subject_token_type=${TOKEN_TYPE_ACCESS}" \
      --data-urlencode "audience=${audience}"
}

# expect_refused <description> <http status> <response file>: 4xx, an "error", no access token.
expect_refused() {
  local desc="$1" code="$2" file="$3"
  if [[ "${code}" =~ ^4[0-9][0-9]$ ]] && jq -e '(.error | type == "string") and (has("access_token") | not)' "${file}" >/dev/null 2>&1; then
    ok "${desc} (HTTP ${code}, error=$(jq -r .error "${file}"))"
  else
    ko "${desc} (HTTP ${code})"
  fi
}

# ------------------------------------------------------------------------------------------------
section "Waiting for Keycloak (${KEYCLOAK_URL}), at most ${WAIT_SECONDS}s"
deadline=$((SECONDS + WAIT_SECONDS))
discovery=""
until discovery="$(curl -fsS --max-time 5 "${ISSUER}/.well-known/openid-configuration" 2>/dev/null)"; do
  if ((SECONDS >= deadline)); then
    echo "Keycloak did not serve ${ISSUER}/.well-known/openid-configuration within ${WAIT_SECONDS}s" >&2
    echo "(no realm imported? check: docker compose logs keycloak)" >&2
    exit 1
  fi
  sleep 3
done
ok "realm '${REALM}' is served"
# The issuer trap: it must be the pinned frontend URL, whatever host name the request used.
expect "discovery issuer is ${ISSUER}" ".issuer == \"${ISSUER}\"" "${discovery}"
expect "token endpoint is advertised" '.token_endpoint | endswith("/protocol/openid-connect/token")' "${discovery}"
expect "token exchange grant type is advertised" ".grant_types_supported | index(\"${GRANT_EXCHANGE}\") != null" "${discovery}"

# ------------------------------------------------------------------------------------------------
section "Password grant on 'frontend' (tests/local only)"
subject_exp=""
subject_jti=""
alice_sub=""
for user in alice bob; do
  if ! password_grant frontend "${user}" "${user}" "${user}-frontend"; then
    ko "${user}: password grant on frontend"
    continue
  fi
  token="$(<"${WORK}/${user}-frontend.jwt")"
  claims="$(jwt_claims "${token}")"
  info "${user}: access token <${#token} chars>, typ=$(jq -r '.typ // "?"' <<<"${claims}"), jti $(jq -r 'if .jti then "present" else "absent" end' <<<"${claims}"), aud JSON type=$(jq -r '(.aud | type)' <<<"${claims}")"
  expect "${user}: iss is the pinned issuer" ".iss == \"${ISSUER}\"" "${claims}"
  expect "${user}: azp is frontend" '.azp == "frontend"' "${claims}"
  expect "${user}: aud contains ${MCP_CLIENT_ID}" "[.aud] | flatten | index(\"${MCP_CLIENT_ID}\") != null" "${claims}"
  expect "${user}: aud does not contain ${TARGET_AUDIENCE}" "[.aud] | flatten | index(\"${TARGET_AUDIENCE}\") == null" "${claims}"
  expect "${user}: lifetime is 300 s" '(.exp - .iat) == 300' "${claims}"
  expect "${user}: sub is present" '.sub | type == "string" and length > 0' "${claims}"
  if [[ "${user}" == "alice" ]]; then
    expect "alice: resource_access.${MCP_CLIENT_ID}.roles == [operator]" ".resource_access[\"${MCP_CLIENT_ID}\"].roles == [\"operator\"]" "${claims}"
    alice_sub="$(jq -r .sub <<<"${claims}")"
    subject_exp="$(jq -r .exp <<<"${claims}")"
    subject_jti="$(jq -r '.jti // "none"' <<<"${claims}")"
  else
    expect "bob: resource_access.${MCP_CLIENT_ID}.roles == [viewer]" ".resource_access[\"${MCP_CLIENT_ID}\"].roles == [\"viewer\"]" "${claims}"
  fi
  expect "${user}: no other client in resource_access" ".resource_access | keys == [\"${MCP_CLIENT_ID}\"]" "${claims}"
done

# ------------------------------------------------------------------------------------------------
section "Negative case: token of 'other-app'"
if password_grant other-app alice alice "alice-other"; then
  claims="$(jwt_claims "$(<"${WORK}/alice-other.jwt")")"
  info "other-app token claims: azp=$(jq -r '.azp // "?"' <<<"${claims}"), aud=$(jq -c '.aud // "absent"' <<<"${claims}")"
  expect "other-app token has NO ${MCP_CLIENT_ID} audience" "[.aud // empty] | flatten | index(\"${MCP_CLIENT_ID}\") == null" "${claims}"
  expect "other-app token carries no ${MCP_CLIENT_ID} role" "((.resource_access // {}) | has(\"${MCP_CLIENT_ID}\")) | not" "${claims}"
else
  ko "other-app: password grant"
fi

# ------------------------------------------------------------------------------------------------
section "Negative case: token of 'rogue-app' (has the MCP server audience, wrong azp)"
# This token is what makes the azp allowlist of the MCP server relevant: the audience alone would
# let it in. The server must answer 401 (checked by app-smoke.py, profile "app").
if password_grant rogue-app alice alice "alice-rogue"; then
  claims="$(jwt_claims "$(<"${WORK}/alice-rogue.jwt")")"
  info "rogue-app token claims: azp=$(jq -r '.azp // "?"' <<<"${claims}"), aud=$(jq -c '.aud // "absent"' <<<"${claims}")"
  expect "rogue-app token has azp == rogue-app" '.azp == "rogue-app"' "${claims}"
  expect "rogue-app token HAS the ${MCP_CLIENT_ID} audience" "[.aud // empty] | flatten | index(\"${MCP_CLIENT_ID}\") != null" "${claims}"
  expect "rogue-app token carries no ${MCP_CLIENT_ID} role" "((.resource_access // {}) | has(\"${MCP_CLIENT_ID}\")) | not" "${claims}"
else
  ko "rogue-app: password grant"
fi

# ------------------------------------------------------------------------------------------------
section "Token exchange by ${MCP_CLIENT_ID} (alice's token, audience=${TARGET_AUDIENCE}, no scope)"
if [[ -s "${WORK}/alice-frontend.jwt" ]]; then
  code="$(exchange "${MCP_CLIENT_ID}" "${MCP_CLIENT_SECRET}" "${WORK}/alice-frontend.jwt" "${TARGET_AUDIENCE}" "exchange-ok")"
  if [[ "${code}" == "200" ]] && jq -e '.access_token | type == "string"' "${WORK}/exchange-ok.json" >/dev/null 2>&1; then
    ok "exchange accepted (HTTP 200)"
    jq -r '.access_token' "${WORK}/exchange-ok.json" >"${WORK}/exchange-ok.jwt"
    claims="$(jwt_claims "$(<"${WORK}/exchange-ok.jwt")")"
    info "exchanged token <$(wc -c <"${WORK}/exchange-ok.jwt" | tr -d ' ') chars>, typ=$(jq -r '.typ // "?"' <<<"${claims}"), aud JSON type=$(jq -r '(.aud | type)' <<<"${claims}"), issued_token_type=$(jq -r '.issued_token_type // "?"' "${WORK}/exchange-ok.json")"
    # aud is a JSON string when it holds a single value (StringOrArray serializer): normalise.
    expect "exchanged aud == [\"${TARGET_AUDIENCE}\"] exactly" "[.aud] | flatten == [\"${TARGET_AUDIENCE}\"]" "${claims}"
    expect "exchanged sub == alice's sub" ".sub == \"${alice_sub}\"" "${claims}"
    expect "exchanged azp == ${MCP_CLIENT_ID}" ".azp == \"${MCP_CLIENT_ID}\"" "${claims}"
    expect "exchanged iss is the pinned issuer" ".iss == \"${ISSUER}\"" "${claims}"
    expect "exchanged exp <= subject exp (${subject_exp})" ".exp <= ${subject_exp}" "${claims}"
    expect "exchanged token is not the subject token" ".jti != null and .jti != \"${subject_jti}\"" "${claims}"
    expect "exchanged token has no ${MCP_CLIENT_ID} audience" "[.aud] | flatten | index(\"${MCP_CLIENT_ID}\") == null" "${claims}"
    expect "no act claim (standard exchange is impersonation-free)" 'has("act") | not' "${claims}"
    info "exchanged scope claim: $(jq -c '.scope // "absent"' <<<"${claims}"); resource_access: $(jq -c '.resource_access // "absent"' <<<"${claims}")"
  else
    ko "exchange accepted (HTTP ${code}: $(jq -r '[.error, .error_description] | map(select(. != null)) | join(": ")' "${WORK}/exchange-ok.json" 2>/dev/null || true))"
  fi

  code="$(exchange "${MCP_CLIENT_ID}" "wrong-secret-on-purpose" "${WORK}/alice-frontend.jwt" "${TARGET_AUDIENCE}" "exchange-badsecret")"
  expect_refused "exchange with a wrong client secret is refused" "${code}" "${WORK}/exchange-badsecret.json"

  code="$(exchange "${MCP_CLIENT_ID}" "${MCP_CLIENT_SECRET}" "${WORK}/alice-frontend.jwt" "frontend" "exchange-otheraud")"
  expect_refused "exchange for an audience that is not granted (frontend) is refused" "${code}" "${WORK}/exchange-otheraud.json"

  if [[ -s "${WORK}/alice-other.jwt" ]]; then
    code="$(exchange "${MCP_CLIENT_ID}" "${MCP_CLIENT_SECRET}" "${WORK}/alice-other.jwt" "${TARGET_AUDIENCE}" "exchange-otherapp")"
    expect_refused "exchange of an other-app token (not in the audience) is refused" "${code}" "${WORK}/exchange-otherapp.json"
  fi
else
  ko "no token for alice, exchange skipped"
fi

# ------------------------------------------------------------------------------------------------
printf '\n%d passed, %d failed\n' "${PASS}" "${FAIL}"
if ((FAIL > 0)); then
  exit 1
fi
