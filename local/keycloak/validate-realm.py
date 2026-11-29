#!/usr/bin/env python3
"""Static checks of the Keycloak realm import file and of the fake third-party stubs.

Run:  python3 -I local/keycloak/validate-realm.py [realm-file]

This does NOT start Keycloak. It only proves that the JSON is well formed, that every role, client,
scope mapping and audience mapper referenced in the realm exists, and that the security invariants
of the contract hold (fullScopeAllowed=false, no optional scope on the MCP client, 300 s tokens,
secret by placeholder, ...). The behaviour of Keycloak itself is checked by smoke.sh (compose) and by
the Testcontainers ITs of the module.
"""
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REALM_FILE = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else HERE / "realm" / "remediation-realm.json"
STUBS_DIR = HERE.parent / "remediation-api" / "mappings"

# Client scopes that Keycloak creates by itself when the realm file has no "clientScopes" section
# (RealmManager.isCreateDefaultClientScopes). An unknown name is only a WARN in Keycloak (the import
# ignores it), so it is an error here.
BUILTIN_SCOPES = {"basic", "acr", "roles", "profile", "email", "web-origins", "address", "phone",
                  "offline_access", "microprofile-jwt", "organization"}
EXPECTED_CLIENTS = {"frontend", "remediation-mcp-server", "remediation-api", "other-app", "rogue-app"}
# Must match remediation.idp.authorized-parties of the module (application.yaml default).
AUTHORIZED_PARTIES = {"frontend"}
EXPECTED_ROLES = {"viewer", "operator"}

errors = []


def check(condition, message):
    if not condition:
        errors.append(message)


def main():
    realm = json.loads(REALM_FILE.read_text(encoding="utf-8"))
    raw = REALM_FILE.read_text(encoding="utf-8")

    # Keycloak stores descriptions in VARCHAR(255) columns: a longer one makes the whole import fail and
    # Keycloak does not start (seen in CI, run 46263139257: "Value too long for column DESCRIPTION
    # CHARACTER VARYING(255)"). The limit comes from that error for clients; applied to every description
    # as a conservative bound.
    def descriptions(node, path="realm"):
        if isinstance(node, dict):
            for key, value in node.items():
                if key == "description" and isinstance(value, str):
                    yield path, value
                yield from descriptions(value, f"{path}.{key}")
        elif isinstance(node, list):
            for index, value in enumerate(node):
                yield from descriptions(value, f"{path}[{index}]")

    for where, text in descriptions(realm):
        check(len(text) <= 255, f"{where}: description is {len(text)} characters, Keycloak accepts at most 255")

    check(realm.get("realm") == "remediation", "realm name must be 'remediation'")
    check(realm.get("accessTokenLifespan") == 300, "accessTokenLifespan must be 300")
    check("clientScopes" not in realm,
          "no 'clientScopes' section: Keycloak must create its default scopes (basic, roles, ...)")

    clients = {c["clientId"]: c for c in realm.get("clients", [])}
    check(set(clients) == EXPECTED_CLIENTS, f"clients must be {sorted(EXPECTED_CLIENTS)}, got {sorted(clients)}")
    check(len(clients) == len(realm.get("clients", [])), "duplicate clientId")

    # Roles of the MCP client
    roles_by_client = {cid: {r["name"] for r in rs}
                       for cid, rs in realm.get("roles", {}).get("client", {}).items()}
    for cid in roles_by_client:
        check(cid in clients, f"roles.client references unknown client {cid}")
    check(roles_by_client.get("remediation-mcp-server") == EXPECTED_ROLES,
          "remediation-mcp-server must define exactly viewer and operator")
    check("realm" not in realm.get("roles", {}), "no custom realm role expected")

    # Role scope mappings (clientScopeMappings: key = client owning the roles, "client" = receiver)
    for owner, mappings in realm.get("clientScopeMappings", {}).items():
        check(owner in clients, f"clientScopeMappings: unknown role owner {owner}")
        for m in mappings:
            check(m.get("client") in clients, f"clientScopeMappings: unknown receiving client {m.get('client')}")
            check("clientScope" not in m, "clientScopeMappings: use 'client' not 'clientScope'")
            for role in m.get("roles", []):
                check(role in roles_by_client.get(owner, set()), f"clientScopeMappings: unknown role {owner}/{role}")
    scoped = {m["client"]: set(m["roles"]) for m in realm.get("clientScopeMappings", {}).get("remediation-mcp-server", [])}
    check(scoped.get("frontend") == EXPECTED_ROLES, "frontend must have a scope mapping on viewer+operator")
    check(set(scoped) == {"frontend"}, "only frontend may have a role scope mapping on the MCP roles")
    check("scopeMappings" not in realm, "no realm-role scope mapping expected")

    # Per-client invariants
    for cid, c in clients.items():
        check(c.get("fullScopeAllowed") is False, f"{cid}: fullScopeAllowed must be false")
        check(c.get("serviceAccountsEnabled") is False, f"{cid}: serviceAccountsEnabled must be false")
        check(c.get("implicitFlowEnabled") is False, f"{cid}: implicit flow must be off")
        check(c.get("optionalClientScopes") == [], f"{cid}: optionalClientScopes must be an explicit empty list")
        default_scopes = c.get("defaultClientScopes")
        check(isinstance(default_scopes, list) and default_scopes, f"{cid}: defaultClientScopes must be explicit")
        for s in default_scopes or []:
            check(s in BUILTIN_SCOPES, f"{cid}: unknown client scope {s}")
        for mapper in c.get("protocolMappers", []):
            check(mapper.get("protocol") == "openid-connect", f"{cid}: mapper protocol")
            if mapper.get("protocolMapper") == "oidc-audience-mapper":
                aud = mapper["config"].get("included.client.audience")
                check(aud in clients, f"{cid}: audience mapper targets unknown client {aud}")
                check(mapper["config"].get("access.token.claim") == "true", f"{cid}: audience mapper not in access token")
                check(mapper["config"].get("id.token.claim") == "false", f"{cid}: audience mapper must stay out of ID token")

    fe, mcp, api, other, rogue = (clients[k] for k in ("frontend", "remediation-mcp-server", "remediation-api", "other-app", "rogue-app"))
    check(fe["publicClient"] is True and fe["attributes"].get("pkce.code.challenge.method") == "S256", "frontend: public + PKCE S256")
    check("roles" in fe["defaultClientScopes"], "frontend needs the 'roles' scope (resource_access claim)")
    check(["remediation-mcp-server"] == [m["config"]["included.client.audience"] for m in fe["protocolMappers"]],
          "frontend: exactly one audience mapper, for remediation-mcp-server")
    check(mcp["publicClient"] is False and mcp["clientAuthenticatorType"] == "client-secret", "mcp client: confidential, client-secret")
    check(mcp["secret"] == "${MCP_CLIENT_SECRET}", "mcp client: secret must be the ${MCP_CLIENT_SECRET} placeholder")
    check(mcp["attributes"].get("standard.token.exchange.enabled") == "true", "mcp client: standard.token.exchange.enabled")
    check(mcp["standardFlowEnabled"] is False and mcp["directAccessGrantsEnabled"] is False, "mcp client: no interactive/password flow")
    check("roles" not in mcp["defaultClientScopes"],
          "mcp client: no 'roles' scope (Keycloak drops resource_access of non-audience clients from the exchanged token)")
    check(["remediation-api"] == [m["config"]["included.client.audience"] for m in mcp["protocolMappers"]],
          "mcp client: exactly one audience mapper, for remediation-api")
    check(api["publicClient"] is False and api["standardFlowEnabled"] is False and api["directAccessGrantsEnabled"] is False,
          "remediation-api: confidential, no flow")
    check(other["publicClient"] is True and not other.get("protocolMappers"), "other-app: public, no mapper")
    check("roles" not in other["defaultClientScopes"], "other-app: no roles scope")
    # rogue-app: the token HAS the MCP server audience (that is the point) but its azp is not authorized.
    check(rogue["publicClient"] is True and rogue["directAccessGrantsEnabled"] is True, "rogue-app: public, password grant (tests only)")
    check(["remediation-mcp-server"] == [m["config"]["included.client.audience"] for m in rogue.get("protocolMappers", [])],
          "rogue-app: exactly one audience mapper, for remediation-mcp-server")
    check("rogue-app" not in AUTHORIZED_PARTIES, "rogue-app must not be an authorized party")
    check("roles" not in rogue["defaultClientScopes"] and "rogue-app" not in scoped, "rogue-app: no roles scope, no role scope mapping")
    check(not other.get("protocolMappers"), "other-app must keep NO audience mapper (it is the no-audience case)")

    # Placeholders: only MCP_CLIENT_SECRET is allowed (an unresolved ${X} stays literal at import)
    check(set(re.findall(r"\$\{([^}]*)\}", raw)) == {"MCP_CLIENT_SECRET"}, "only ${MCP_CLIENT_SECRET} may be a placeholder")

    # Users
    users = {u["username"]: u for u in realm.get("users", [])}
    check(set(users) == {"alice", "bob"}, "users must be alice and bob")
    expected = {"alice": ["operator"], "bob": ["viewer"]}
    for name, u in users.items():
        check(u.get("enabled") is True, f"{name}: enabled")
        check(u.get("emailVerified") is True and u.get("email") and u.get("firstName") and u.get("lastName"),
              f"{name}: complete profile (otherwise the password grant can fail with 'Account is not fully set up')")
        check(not u.get("requiredActions"), f"{name}: no required action")
        check(u["credentials"][0]["temporary"] is False and u["credentials"][0]["type"] == "password", f"{name}: permanent password")
        check(u.get("clientRoles") == {"remediation-mcp-server": expected[name]}, f"{name}: client roles {expected[name]}")
        for cid, rs in u.get("clientRoles", {}).items():
            for r in rs:
                check(r in roles_by_client.get(cid, set()), f"{name}: unknown role {cid}/{r}")

    # No import of the downscope policy yet (stage 2 of the contract)
    for forbidden in ("clientPolicies", "clientProfiles", "downscope-assertion-grant-enforcer"):
        check(forbidden not in raw, f"{forbidden} must not be in the initial import")

    # Fake third-party stubs
    check(STUBS_DIR.is_dir(), "stubs directory missing")
    priorities = {}
    for f in sorted(STUBS_DIR.glob("*.json")):
        stub = json.loads(f.read_text(encoding="utf-8"))
        req, resp = stub["request"], stub["response"]
        check(isinstance(resp.get("status"), int), f"{f.name}: response.status")
        check("priority" in stub, f"{f.name}: explicit priority")
        for key in ("urlPathPattern", "urlPattern"):
            if key in req:
                re.compile(req[key])
        auth = req.get("headers", {}).get("Authorization", {}).get("matches")
        if auth:
            re.compile(auth)
            check(re.fullmatch(auth, "Bearer " + "a" * 30), f"{f.name}: bearer regex rejects a plain token")
            check(not re.fullmatch(auth, "Bearer abc"), f"{f.name}: bearer regex accepts a too short token")
        priorities[f.name] = stub["priority"]
    unauthorized = [n for n, p in priorities.items() if p == max(priorities.values())]
    check(unauthorized == ["99-unauthorized.json"], "the 401 catch-all must have the lowest priority")

    if errors:
        print("FAILED:")
        for e in errors:
            print(" -", e)
        return 1
    print(f"OK: {len(clients)} clients, {sum(len(v) for v in roles_by_client.values())} client roles, "
          f"{len(users)} users, {len(priorities)} stubs; realm references are consistent.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
