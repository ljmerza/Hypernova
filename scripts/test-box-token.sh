#!/usr/bin/env bash
# The box with a real login (docs/LINUX.md, "The box"): a throwaway box signed in with the long-lived
# token in <env-file> (CLAUDE_CODE_OAUTH_TOKEN=…, from `claude setup-token`), one "[Hypernova test]"
# prompt to the real model through it, then a check that this computer's own Claude Code is still
# signed in, as it was before. It spends one small prompt on the subscription. Run it with the owner.
#
#   scripts/test-box-token.sh <env-file> [--no-build]
#
# The token is never printed: only whether the box's log or answers contain it. Nothing of the host's
# ~/.claude is mounted. The box, its volumes and the image tag it built are removed afterwards.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="${1:-}"
[ -n "$ENV_FILE" ] && [ -r "$ENV_FILE" ] || { echo "usage: scripts/test-box-token.sh <env-file> [--no-build]" >&2; exit 2; }
BUILD=1
[ "${2:-}" = --no-build ] && BUILD=0
IMAGE="${HYPERNOVA_BOX_E2E_IMAGE:-hypernova-box-tokentest}"
NAME="hypernova-box-tokentest-$$"

PASS=0 FAIL=0
ok() { printf '  \033[32m✓\033[0m %s\n' "$1"; PASS=$((PASS + 1)); }
bad() { FAIL=$((FAIL + 1)); printf '  \033[31m✗\033[0m %s\n' "$1"; [ -n "${2:-}" ] && printf '%s\n' "$2" | sed 's/^/      /' | head -20; return 0; }
# Whether the host's own Claude Code says it's signed in: true, false or unknown. Only that field.
host_login() {
  local bin
  bin="$(command -v claude || echo "$HOME/.local/bin/claude")"
  "$bin" auth status --json 2>/dev/null | python3 -I -c 'import json,sys
try: print(str(json.load(sys.stdin).get("loggedIn")).lower())
except Exception: print("unknown")' || echo unknown
}
# The token's value, read here only to look for it, never printed.
TOKEN_VALUE="$(sed -n 's/^CLAUDE_CODE_OAUTH_TOKEN=//p' "$ENV_FILE" | head -n 1)"
[ -n "$TOKEN_VALUE" ] || { echo "test-box-token.sh: $ENV_FILE has no CLAUDE_CODE_OAUTH_TOKEN= line" >&2; exit 2; }
contains_token() { printf '%s' "$1" | grep -qF -- "$TOKEN_VALUE"; }

cleanup() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  docker volume rm "$NAME-home" "$NAME-work" >/dev/null 2>&1 || true
  [ "$BUILD" -eq 1 ] && docker image rm "$IMAGE" >/dev/null 2>&1 || true
}
trap cleanup EXIT

before="$(host_login)"
echo "This computer's Claude Code, before: loggedIn=$before"
if [ "$BUILD" -eq 1 ]; then
  echo "Building $IMAGE…"
  docker build -q -f "$ROOT/Dockerfile.box" -t "$IMAGE" "$ROOT" >/dev/null
fi
docker run -d --name "$NAME" --hostname "$NAME" --cap-add NET_ADMIN --env-file "$ENV_FILE" \
  -v "$NAME-home:/home/hypernova" -v "$NAME-work:/work" "$IMAGE" >/dev/null
up=""
for _ in $(seq 1 120); do
  up="$(docker exec "$NAME" curl -fsS --max-time 2 http://127.0.0.1:47321/v1/health 2>/dev/null || true)"
  [ -n "$up" ] && break
  sleep 1
done
[ -n "$up" ] && ok "the box is up" || bad "the box didn't come up" "$(docker logs "$NAME" 2>&1 | grep '^box:' | tail -20)"
log="$(docker logs "$NAME" 2>&1)"
printf '%s\n' "$log" | grep -q 'box: Claude Code signs in with CLAUDE_CODE_OAUTH_TOKEN' && ok "the box says it signs in with the token" || bad "the box didn't see the token" "$(printf '%s\n' "$log" | grep '^box:')"

status="$(docker exec -u hypernova -w /work "$NAME" claude auth status --json 2>&1 || true)"
contains_token "$status" && bad "claude auth status printed the token" || ok "claude auth status doesn't print the token"
logged="$(printf '%s' "$status" | python3 -I -c 'import json,sys
try:
  d=json.load(sys.stdin); print(str(d.get("loggedIn")).lower(), d.get("authMethod") or d.get("apiProvider") or "")
except Exception: print("unknown")' 2>/dev/null || echo unknown)"
case "$logged" in true*) ok "the box's Claude Code is signed in ($logged)" ;; *) bad "the box's Claude Code isn't signed in: $logged" ;; esac

answer="$(docker exec -u hypernova -w /work "$NAME" timeout 180 claude -p --model haiku --settings '{"disableAllHooks":true}' '[Hypernova test] Reply with the single word pong.' 2>&1 || true)"
contains_token "$answer" && bad "the answer has the token in it" || true
if printf '%s' "$answer" | grep -qi pong; then ok "one [Hypernova test] prompt answered through the token"; else bad "the prompt wasn't answered" "$answer"; fi

log="$(docker logs "$NAME" 2>&1)"
contains_token "$log" && bad "the box's log has the token in it" || ok "the box's log never has the token"

after="$(host_login)"
echo "This computer's Claude Code, after: loggedIn=$after"
if [ "$after" = true ] && [ "$after" = "$before" ]; then ok "this computer's own Claude Code is still signed in"; else bad "this computer's Claude Code changed: $before → $after"; fi

printf '\n%s passed, %s failed.\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
