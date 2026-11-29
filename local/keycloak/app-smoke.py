#!/usr/bin/env python3
"""Smoke test of the MCP server CONTAINER (compose profile "app") against the real Keycloak.

    cd local/keycloak
    MCP_CLIENT_SECRET=... docker compose --profile app up -d --build --wait
    python3 -I app-smoke.py

It proves what neither the module's ITs nor smoke.sh can: that the container image starts, that the
issuer pinning works across the two host names (token fetched at localhost:8180, validated and
exchanged by the container through keycloak:8080), and that a real MCP client exchange works end to
end up to the fake third party (WireMock). The server runs in dry-run: the status read is real, the
mutating calls are not made.

Standard library only. Environment: KEYCLOAK_URL (default http://localhost:8180), MCP_URL (default
http://127.0.0.1:8081), WAIT_SECONDS (default 180).

MCP over Streamable HTTP, what the server requires (MCP spec 2025-06-18, transports):
  * every request is a POST to /mcp carrying "Authorization: Bearer <token>" (never in the query
    string, never as a tool argument);
  * "Accept: application/json, text/event-stream" is mandatory (the reply is JSON or an SSE stream);
  * the reply to "initialize" carries an "Mcp-Session-Id" header, to be sent back on every later
    request, together with "MCP-Protocol-Version" (the version negotiated by initialize);
  * "notifications/initialized" has no id and is answered with 202 and no body.

No token or secret is ever printed: output goes through scrub(), and every response received is
checked for JWT-like strings and for the client secret.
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
MCP_HEADERS = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}

passed = 0
failed = 0
seen_texts = []  # every MCP server response body and header value, scanned at the end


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


class McpSession:
    """One MCP session of one user (its own initialize, its own Mcp-Session-Id)."""

    def __init__(self, token):
        self.token = token
        self.session_id = None
        self.protocol_version = None
        self.next_id = 1

    def _headers(self):
        headers = dict(MCP_HEADERS)
        headers["Authorization"] = f"Bearer {self.token}"
        if self.session_id:
            headers["Mcp-Session-Id"] = self.session_id
        if self.protocol_version:
            headers["MCP-Protocol-Version"] = self.protocol_version
        return headers

    def post(self, method, params=None, notification=False):
        message = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            message["params"] = params
        request_id = None
        if not notification:
            request_id = self.next_id
            self.next_id += 1
            message["id"] = request_id
        status, headers, text = http("POST", f"{MCP_URL}/mcp", self._headers(), json.dumps(message))
        return status, headers, (None if notification else parse_reply(headers.get("content-type", ""), text, request_id)), text

    def initialize(self):
        status, headers, reply, text = self.post("initialize", {
            "protocolVersion": "2025-06-18", "capabilities": {},
            "clientInfo": {"name": "app-smoke", "version": "0"}})
        if status != 200 or not reply or "result" not in reply:
            return False, status, text
        self.session_id = headers.get("mcp-session-id")
        self.protocol_version = reply["result"].get("protocolVersion")
        status, _, _, text = self.post("notifications/initialized", notification=True)
        return status in (200, 202), status, text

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
    status, headers, _ = http("POST", f"{MCP_URL}/mcp", MCP_HEADERS,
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
        status, headers, _, _ = McpSession(token).post("initialize", {
            "protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "app-smoke", "version": "0"}})
        check(status == 401, f"{label} token ({why}): 401 (got {status})")

    print("\n== alice (operator) over MCP")
    session = McpSession(alice)
    initialized, status, text = session.initialize()
    check(initialized, f"initialize + notifications/initialized (HTTP {status})")
    check(bool(session.session_id), "Mcp-Session-Id returned by initialize")
    print(f"  info  negotiated protocol version: {session.protocol_version}")
    status, _, reply, _ = session.post("tools/list")
    names = sorted(t.get("name") for t in (reply or {}).get("result", {}).get("tools", []))
    check(names == ["clear_service_cache", "get_service_status", "restart_service", "scale_service"], f"tools/list: {names}")
    answer = session.call("get_service_status", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DONE", f"get_service_status shop-api: outcome DONE (got {scrub(answer)})")
    check(bool(answer) and answer.get("state") == "RUNNING" and answer.get("replicas") == 3,
          "state RUNNING, replicas 3 (the stub of the fake third party, reached with an exchanged token)")
    answer = session.call("get_service_status", {"service": "billing-api"})
    check(bool(answer) and answer.get("state") == "DEGRADED", f"billing-api is DEGRADED (got {scrub(answer)})")
    answer = session.call("restart_service", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DRY_RUN", f"restart_service shop-api: DRY_RUN (got {scrub(answer)})")
    answer = session.call("get_service_status", {"service": "not-managed"})
    check(bool(answer) and answer.get("outcome") == "UNKNOWN_SERVICE", f"unmanaged service: UNKNOWN_SERVICE (got {scrub(answer)})")

    print("\n== bob (viewer) over MCP")
    session = McpSession(bob)
    initialized, status, _ = session.initialize()
    check(initialized, f"initialize + notifications/initialized (HTTP {status})")
    answer = session.call("get_service_status", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DONE", f"viewer may read (got {scrub(answer)})")
    answer = session.call("restart_service", {"service": "shop-api"})
    check(bool(answer) and answer.get("outcome") == "DENIED", f"viewer may not restart: DENIED (got {scrub(answer)})")

    print("\n== Nothing sensitive in any response")
    everything = "\n".join(seen_texts)
    check(not JWT_RE.search(everything), "no JWT-like string in any response of the MCP server")
    if CLIENT_SECRET:
        check(CLIENT_SECRET not in everything, "the client secret appears in no response")

    print(f"\n{passed} passed, {failed} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
