#!/usr/bin/env python3
"""Smoke test of the MCP server CONTAINER (compose profile "app") against the real Keycloak.

    cd local/keycloak
    MCP_CLIENT_SECRET=... docker compose --profile app up -d --build --wait
    python3 -I app-smoke.py

It proves what neither the module's ITs nor smoke.sh can: that the container image starts, that the
issuer pinning works across the two host names (token fetched at localhost:8180, validated and
exchanged by the container through keycloak:8080), and that a real MCP exchange works end to end up
to the fake third party (WireMock). The server runs in dry-run: the status read is real, the
mutating calls are not made.

Standard library only. Environment: KEYCLOAK_URL (default http://localhost:8180), MCP_URL (default
http://127.0.0.1:8081), WAIT_SECONDS (default 180).

PROTOCOL: MCP revision 2026-07-28 ("MODERN", the default of the server; REMEDIATION_MCP_PROTOCOL=STREAMABLE
is the fallback, proven by the module's own IT, not here). What this revision requires on Streamable HTTP
(spec: docs/specification/2026-07-28/basic/transports/streamable-http.mdx and server/discover.mdx):
  * no "initialize", no "notifications/initialized", no "Mcp-Session-Id": every request is a
    self-contained POST to /mcp;
  * every request body carries params._meta with "io.modelcontextprotocol/protocolVersion",
    "io.modelcontextprotocol/clientInfo" and "io.modelcontextprotocol/clientCapabilities";
  * headers on every POST: "Accept: application/json, text/event-stream" (the reply is a JSON object
    or a request-scoped SSE stream), "MCP-Protocol-Version" (equal to the _meta value),
    "Mcp-Method" (the JSON-RPC method) and, for tools/call, "Mcp-Name" (the tool name);
  * "server/discover" returns supportedVersions, capabilities and _meta serverInfo;
  * the token travels in "Authorization: Bearer" on every request, never in the query string or as a
    tool argument.

No token or secret is ever printed: output goes through scrub(), and every response received from the
MCP server is checked for JWT-like strings and for the client secret.
"""
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

KEYCLOAK_URL = os.environ.get("KEYCLOAK_URL", "http://localhost:8180").rstrip("/")
MCP_URL = os.environ.get("MCP_URL", "http://127.0.0.1:8081").rstrip("/")
WAIT_SECONDS = int(os.environ.get("WAIT_SECONDS", "180"))
ISSUER = f"{KEYCLOAK_URL}/realms/remediation"
TOKEN_URL = f"{ISSUER}/protocol/openid-connect/token"
CLIENT_SECRET = os.environ.get("MCP_CLIENT_SECRET", "")

JWT_RE = re.compile(r"eyJ[A-Za-z0-9_-]{10,}\.")
PROTOCOL_VERSION = "2026-07-28"
MCP_HEADERS = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream",
               "MCP-Protocol-Version": PROTOCOL_VERSION}
CLIENT_INFO = {"name": "app-smoke", "version": "0"}

passed = 0
failed = 0
seen_texts = []  # every MCP server response body and header value, scanned at the end
mcp_response_headers = set()  # header names of every MCP server response


def scrub(text):
    return JWT_RE.sub("<jwt>", str(text))


def ok(msg):
    global passed
    passed += 1
    print(f"  ok    {msg}")


def ko(msg):
    global failed
    failed += 1
    print(f"  FAIL  {scrub(msg)}")


def check(cond, msg):
    (ok if cond else ko)(msg)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


OPENER = urllib.request.build_opener(NoRedirect)


def http(method, url, headers=None, body=None):
    """Returns (status, headers dict with lower-case keys, body text). Never raises on HTTP errors."""
    data = None if body is None else (body if isinstance(body, bytes) else body.encode("utf-8"))
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    try:
        with OPENER.open(req, timeout=30) as resp:
            status, hdrs, raw = resp.status, resp.headers, resp.read()
    except urllib.error.HTTPError as err:
        status, hdrs, raw = err.code, err.headers, err.read()
    except (urllib.error.URLError, OSError) as err:
        return 0, {}, f"connection error: {type(err).__name__}"
    text = raw.decode("utf-8", errors="replace")
    lowered = {k.lower(): v for k, v in hdrs.items()}
    if url.startswith(MCP_URL):  # responses of the MCP server only (Keycloak legitimately returns tokens)
        seen_texts.append(text)
        seen_texts.extend(lowered.values())
        mcp_response_headers.update(lowered)
    return status, lowered, text


def password_grant(client_id, user):
    form = urllib.parse.urlencode({"grant_type": "password", "client_id": client_id,
                                   "username": user, "password": user})
    status, _, text = http("POST", TOKEN_URL, {"Content-Type": "application/x-www-form-urlencoded"}, form)
    if status != 200:
        ko(f"password grant {user}@{client_id}: HTTP {status}")
        return None
    return json.loads(text).get("access_token")


def parse_reply(content_type, text, request_id):
    """The JSON-RPC message with the given id, from a JSON body or an SSE stream."""
    if content_type.startswith("text/event-stream"):
        for line in text.splitlines():
            if line.startswith("data:"):
                try:
                    message = json.loads(line[5:].strip())
                except ValueError:
                    continue
                if message.get("id") == request_id:
                    return message
        return None
    try:
        message = json.loads(text)
    except ValueError:
        return None
    return message if isinstance(message, dict) and message.get("id") == request_id else None


class McpClient:
    """Stateless MCP client of revision 2026-07-28: no handshake, no session, metadata on each request."""

    def __init__(self, token):
        self.token = token
        self.next_id = 1

    def post(self, method, params=None):
        """One JSON-RPC request. Returns (HTTP status, headers, JSON-RPC message or None, raw text)."""
        params = dict(params or {})
        params["_meta"] = {"io.modelcontextprotocol/protocolVersion": PROTOCOL_VERSION,
                           "io.modelcontextprotocol/clientInfo": CLIENT_INFO,
                           "io.modelcontextprotocol/clientCapabilities": {}}
        headers = dict(MCP_HEADERS)
        headers["Authorization"] = f"Bearer {self.token}"
        headers["Mcp-Method"] = method
        if method == "tools/call":
            headers["Mcp-Name"] = params["name"]
        request_id = self.next_id
        self.next_id += 1
        body = json.dumps({"jsonrpc": "2.0", "id": request_id, "method": method, "params": params})
        status, response_headers, text = http("POST", f"{MCP_URL}/mcp", headers, body)
        return status, response_headers, parse_reply(response_headers.get("content-type", ""), text, request_id), text

    def call(self, tool, arguments):
        """Returns the closed tool answer (dict) or None."""
        status, _, reply, _ = self.post("tools/call", {"name": tool, "arguments": arguments})
        if status != 200 or not reply or "result" not in reply:
            return None
        result = reply["result"]
        if isinstance(result.get("structuredContent"), dict):
            return result["structuredContent"]
        for item in result.get("content", []):
            if item.get("type") == "text":
                try:
                    return json.loads(item["text"])
                except ValueError:
                    return None
        return None


def main():
    print(f"== Waiting for the MCP server ({MCP_URL}), at most {WAIT_SECONDS}s")
    deadline = time.monotonic() + WAIT_SECONDS
    while True:
        status, _, text = http("GET", f"{MCP_URL}/actuator/health")
        if status == 200 and '"UP"' in text:
            break
        if time.monotonic() > deadline:
            print("The MCP server did not become healthy (docker compose logs mcp-server)", file=sys.stderr)
            return 1
        time.sleep(3)
    ok("GET /actuator/health is UP")

    print("\n== Without a token")
    status, headers, _ = http("POST", f"{MCP_URL}/mcp", {**MCP_HEADERS, "Mcp-Method": "tools/list"},
                              json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/list"}))
    check(status == 401, f"POST /mcp without token: 401 (got {status})")
    check("resource_metadata" in headers.get("www-authenticate", ""), "WWW-Authenticate contains resource_metadata (RFC 9728)")
    status, _, text = http("GET", f"{MCP_URL}/.well-known/oauth-protected-resource")
    check(status == 200, f"GET /.well-known/oauth-protected-resource: 200 (got {status})")
    try:
        servers = json.loads(text).get("authorization_servers")
    except ValueError:
        servers = None
    check(servers == [ISSUER], f"authorization_servers == [{ISSUER}] (got {servers})")

    print("\n== Tokens from the real Keycloak (password grant, tests only)")
    alice = password_grant("frontend", "alice")
    bob = password_grant("frontend", "bob")
    other = password_grant("other-app", "alice")
    rogue = password_grant("rogue-app", "alice")
    if not (alice and bob and other and rogue):
        print("cannot continue without the four tokens", file=sys.stderr)
        return 1
    ok("tokens obtained (not printed)")

    print("\n== Tokens that must be refused")
    for label, token, why in (("other-app", other, "no audience"), ("rogue-app", rogue, "audience ok but azp not authorized")):
        status, _, _, _ = McpClient(token).post("tools/list")
        check(status == 401, f"{label} token ({why}): 401 (got {status})")

    print("\n== alice (operator) over MCP 2026-07-28 (no handshake)")
    client = McpClient(alice)
    status, _, reply, _ = client.post("server/discover")
    result = (reply or {}).get("result", {})
    check(status == 200 and "result" in (reply or {}), f"server/discover answered (HTTP {status})")
    check(PROTOCOL_VERSION in result.get("supportedVersions", []),
          f"server/discover declares revision {PROTOCOL_VERSION} (got {result.get('supportedVersions')})")
    check("tools" in result.get("capabilities", {}), f"capabilities declare tools (got {sorted(result.get('capabilities', {}))})")
    print(f"  info  server info: {scrub(result.get('_meta', {}).get('io.modelcontextprotocol/serverInfo'))}")
    status, _, reply, _ = client.post("tools/list")
    names = sorted(t.get("name") for t in (reply or {}).get("result", {}).get("tools", []))
    check(names == ["clear_service_cache", "get_service_status", "restart_service", "scale_service"], f"tools/list: {names}")
    answer = client.call("get_service_status", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DONE", f"get_service_status shop-api: outcome DONE (got {scrub(answer)})")
    check(bool(answer) and answer.get("state") == "RUNNING" and answer.get("replicas") == 3,
          "state RUNNING, replicas 3 (the stub of the fake third party, reached with an exchanged token)")
    answer = client.call("get_service_status", {"service": "billing-api"})
    check(bool(answer) and answer.get("state") == "DEGRADED", f"billing-api is DEGRADED (got {scrub(answer)})")
    answer = client.call("restart_service", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DRY_RUN", f"restart_service shop-api: DRY_RUN (got {scrub(answer)})")
    answer = client.call("get_service_status", {"service": "not-managed"})
    check(bool(answer) and answer.get("outcome") == "UNKNOWN_SERVICE", f"unmanaged service: UNKNOWN_SERVICE (got {scrub(answer)})")

    print("\n== bob (viewer) over MCP")
    client = McpClient(bob)
    answer = client.call("get_service_status", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DONE", f"viewer may read (got {scrub(answer)})")
    answer = client.call("restart_service", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DENIED", f"viewer may not restart: DENIED (got {scrub(answer)})")

    print("\n== Nothing sensitive in any response")
    everything = "\n".join(seen_texts)
    check(not JWT_RE.search(everything), "no JWT-like string in any response of the MCP server")
    check("mcp-session-id" not in mcp_response_headers, "no response of the MCP server delivers an Mcp-Session-Id (no protocol session)")
    if CLIENT_SECRET:
        check(CLIENT_SECRET not in everything, "the client secret appears in no response")

    print(f"\n{passed} passed, {failed} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
