#!/usr/bin/env bash
# The box end to end (Dockerfile.box; docs/LINUX.md, "The box"), with no real login and no model:
# builds the image, makes a stand-in for the host's ~/.claude and ~/.claude.json in a temporary
# folder, and runs throwaway boxes from it with a fake token. Checks the configuration carried over
# (what's in and what never is), Claude Code's update at start (and offline), the allowlist (an
# allowed host, a refused one, the host's own network, the published LAN port from the host), the
# pairing code and address in `docker logs`, autonomy off (the session asks) and on (it doesn't),
# with a "[Hypernova test]" session in /work against the repository's fake provider, and that the
# host's own Claude Code got nothing of the box's (by file names only: no file of the host's is read).
#
#   scripts/test-box.sh [--no-build] [--keep]
#
# Names: HYPERNOVA_BOX_E2E_IMAGE (default hypernova-box-e2e) and HYPERNOVA_BOX_E2E_PREFIX (default
# hypernova-box-e2e) for its containers and volumes; HYPERNOVA_BOX_E2E_PORT (default 47334), the
# host port the LAN listener is published on, on 127.0.0.1 only. Everything it made is removed
# afterwards, unless --keep.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
IMAGE="${HYPERNOVA_BOX_E2E_IMAGE:-hypernova-box-e2e}"
PREFIX="${HYPERNOVA_BOX_E2E_PREFIX:-hypernova-box-e2e}"
PORT="${HYPERNOVA_BOX_E2E_PORT:-47334}"
BUILD=1 KEEP=0
for a in "$@"; do
  case "$a" in
    --no-build) BUILD=0 ;;
    --keep) KEEP=1 ;;
    *) echo "test-box.sh: unknown option $a" >&2; exit 2 ;;
  esac
done

PASS=0 FAIL=0
ok() { PASS=$((PASS + 1)); printf '  \033[32m✓\033[0m %s\n' "$1"; }
bad() { FAIL=$((FAIL + 1)); printf '  \033[31m✗\033[0m %s\n' "$1"; [ -n "${2:-}" ] && printf '%s\n' "$2" | sed 's/^/      /' | head -40; return 0; }
expect() {
  local what="$1" text="$2" missing=""
  shift 2
  for p in "$@"; do printf '%s' "$text" | grep -qE -- "$p" || missing="$missing [$p]"; done
  if [ -z "$missing" ]; then ok "$what"; else bad "$what: missing$missing" "$text"; fi
}
refuse() {
  local what="$1" text="$2" found=""
  shift 2
  for p in "$@"; do printf '%s' "$text" | grep -qE -- "$p" && found="$found [$p]"; done
  if [ -z "$found" ]; then ok "$what"; else bad "$what: found$found" "$text"; fi
}
as_user() { local n="$1"; shift; docker exec -u hypernova "$n" "$@"; }

TMP="$(mktemp -d)"
NAMES=()
VOLS=()
cleanup() {
  if [ "$KEEP" -eq 1 ]; then echo "Kept: ${NAMES[*]} (volumes ${VOLS[*]}), $TMP"; return; fi
  for n in "${NAMES[@]}"; do docker rm -f "$n" >/dev/null 2>&1 || true; done
  for v in "${VOLS[@]}"; do docker volume rm "$v" >/dev/null 2>&1 || true; done
  rm -rf "$TMP"
}
trap cleanup EXIT

if [ "$BUILD" -eq 1 ]; then
  echo "Building $IMAGE…"
  docker build -q -f "$ROOT/Dockerfile.box" -t "$IMAGE" "$ROOT" >/dev/null
fi

# ── A stand-in for the host's configuration ────────────────────────────────
H="$TMP/host"
mkdir -p "$H/.claude/skills/box-demo" "$H/.claude/agents" "$H/.claude/plugins/cache/demo" "$H/.claude/projects/-home-someone" "$H/.claude/todos" "$H/.claude/shell-snapshots" "$H/.claude/jobs"
printf '{"env":{"ANTHROPIC_BASE_URL":"http://127.0.0.1:48279","ANTHROPIC_AUTH_TOKEN":"sk-fake"},"model":"sonnet","permissions":{"defaultMode":"bypassPermissions","allow":["Bash(ls:*)"]},"hooks":{"PreToolUse":[{"matcher":"*","hooks":[{"type":"http","url":"http://127.0.0.1:47322/hooks/HOSTSECRET0123","timeout":5}]}],"Stop":[{"hooks":[{"type":"command","command":"true # kept-hook"}]}]}}\n' > "$H/.claude/settings.json"
printf '# Host CLAUDE.md marker\n' > "$H/.claude/CLAUDE.md"
printf -- '---\nname: box-demo\ndescription: a stand-in skill\n---\nbox-demo-skill marker\n' > "$H/.claude/skills/box-demo/SKILL.md"
printf -- '---\nname: helper\ndescription: a stand-in agent\n---\nhelper marker\n' > "$H/.claude/agents/helper.md"
printf '{"version":2,"plugins":{"demo@local":[{"installPath":"/home/someone/.claude/plugins/cache/demo","version":"1"}]}}\n' > "$H/.claude/plugins/installed_plugins.json"
printf 'NEVER-COPY-transcript\n' > "$H/.claude/projects/-home-someone/abc.jsonl"
printf '{"claudeAiOauth":{"accessToken":"NEVER-COPY-credential"}}\n' > "$H/.claude/.credentials.json"
printf 'NEVER-COPY-history\n' > "$H/.claude/history.jsonl"
printf '[]\n' > "$H/.claude/todos/NEVER-COPY.json"
printf '{"mcpServers":{"box-demo-mcp":{"type":"stdio","command":"echo","args":["mcp"]}},"oauthAccount":{"emailAddress":"NEVER-COPY@example.com"},"projects":{"/home/someone":{"NEVER-COPY":true}},"userID":"NEVER-COPY-user"}\n' > "$H/.claude.json"
# No commands/ on this host: skipped.
FAKE_TOKEN="fake-oauth-$(od -An -tx1 -N8 /dev/urandom | tr -d ' \n')"
printf 'CLAUDE_CODE_OAUTH_TOKEN=%s\n' "$FAKE_TOKEN" > "$TMP/box.env"

# The host's own Claude Code, by file names only (never a file's contents), to compare afterwards.
HOST_SESSIONS_BEFORE="$(ls "$HOME/.claude/sessions" 2>/dev/null | sort || true)"

# box <suffix> [docker run options…]: a box with its volumes and the stand-in configuration mounted; its name in $BOXN.
box() {
  local n="$PREFIX-$1"
  shift
  NAMES+=("$n")
  VOLS+=("$n-home" "$n-work")
  docker run -d --name "$n" --hostname "$n" --env-file "$TMP/box.env" \
    -v "$n-home:/home/hypernova" -v "$n-work:/work" \
    -v "$H/.claude:/host-claude/claude:ro" -v "$H/.claude.json:/host-claude/claude.json:ro" \
    "$@" "$IMAGE" >/dev/null
  BOXN="$n"
}
up() {
  for _ in $(seq 1 120); do
    docker exec "$1" curl -fsS --max-time 2 http://127.0.0.1:47321/v1/health >/dev/null 2>&1 && return 0
    [ "$(docker inspect -f '{{.State.Running}}' "$1" 2>/dev/null)" = true ] || return 1
    sleep 1
  done
  return 1
}
logs_until() {
  for _ in $(seq 1 90); do docker logs "$1" 2>&1 | grep -qE -- "$2" && return 0; sleep 1; done
  return 1
}

# The fake provider in the box, on its loopback: a session's first turn runs `touch /work/ran-without-asking`, then it's done.
fake_provider() {
  docker cp "$ROOT/daemon/test/fake-provider" "$1:/tmp/fake" >/dev/null
  docker exec "$1" chown -R hypernova:hypernova /tmp/fake
  local node
  node="$(as_user "$1" cat /opt/hypernova/node-path)"
  docker exec -d -u hypernova "$1" "$node" --input-type=module -e '
const { startFake } = await import("/tmp/fake/server.ts")
const seen = new Set()
await startFake({ port: 48279, dir: "/tmp/fake/state", script: (sid, body) => {
  if (!(body.tools?.length && body.stream === true)) return null
  if (seen.has(sid)) return { blocks: [{ text: "Done." }], outputTokens: 5 }
  seen.add(sid)
  return { blocks: [{ tool: "Bash", input: { command: "touch /work/ran-without-asking" } }], outputTokens: 20 }
} })
setInterval(() => {}, 1 << 30)'
  for _ in $(seq 1 30); do as_user "$1" curl -s --max-time 1 -o /dev/null http://127.0.0.1:48279/ && return 0; sleep 0.5; done
}
# A stand-in phone pairs over the loopback API and prints its token.
pair_phone() {
  local link code
  link="$(as_user "$1" hypernova pair --no-wait 2>&1 | grep -oE 'https://[^ ]+/pair\?c=[^ ]+' | head -n 1)"
  code="$(printf '%s' "$link" | sed -n 's/.*[?&]c=\([^&]*\).*/\1/p')"
  as_user "$1" curl -fsS --max-time 5 -H 'content-type: application/json' -d "{\"code\":\"$code\",\"deviceName\":\"Box test phone\",\"model\":\"Docker\",\"appVersion\":\"0\"}" http://127.0.0.1:47321/v1/pair |
    python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])'
}
# start_session <box> <token>: a "[Hypernova test]" session in /work, as a phone starts one on Ask. Prints its id.
start_session() {
  as_user "$1" curl -fsS --max-time 30 -H "authorization: Bearer $2" -H 'content-type: application/json' \
    -d '{"projectPath":"/work","prompt":"[Hypernova test] touch a file in /work","permissionMode":"default"}' http://127.0.0.1:47321/v1/sessions |
    python3 -c 'import json,sys; print(json.load(sys.stdin)["session"]["id"])'
}
session_view() {
  as_user "$1" curl -fsS --max-time 5 -H "authorization: Bearer $2" http://127.0.0.1:47321/v1/snapshot |
    python3 -c 'import json,sys
d=json.load(sys.stdin)
s=[x for x in d["sessions"] if x["id"]==sys.argv[1]]
print(s[0]["state"], s[0].get("permissionMode")) if s else print("none none")' "$3"
}

# ── Box A: the default (allowlist, autonomy off) ───────────────────────────
echo "Box A: allowlist, autonomy off"
box a --cap-add NET_ADMIN -p "127.0.0.1:$PORT:47323" -e "HYPERNOVA_ADVERTISE=192.168.50.5:$PORT"
A="$BOXN"
if up "$A"; then ok "the box's daemon answers"; else bad "the box's daemon didn't come up" "$(docker logs "$A" 2>&1 | tail -30)"; fi
logs_until "$A" 'pairing \(no phone yet\)' && logs_until "$A" 'It works once' || true
LOG="$(docker logs "$A" 2>&1)"
expect "the log: the allowlist, the configuration carried over, Claude Code's version, autonomy off" "$LOG" \
  'box: firewall: allowlist on: .*example\.com refused, api\.github\.com reachable' \
  'box: config from the host: settings\.json, CLAUDE\.md, skills \(1 file\), agents \(1 file\), plugins \(1 file\), 1 MCP server from ~/\.claude\.json' \
  'box: not on the host, skipped: commands' 'box: Claude Code signs in with CLAUDE_CODE_OAUTH_TOKEN' \
  'box: Claude Code [0-9]+\.[0-9]+\.[0-9]+: the newest|box: Claude Code updated' 'box: autonomy: off'
expect "the log: the pairing QR code and the advertised address" "$LOG" '█' "https://192\.168\.50\.5:$PORT/pair\?c=" "lan=192\.168\.50\.5&lp=$PORT" 'It works once, for [0-9]+ minutes'
refuse "the log never shows the token" "$LOG" "$FAKE_TOKEN"

C="$(as_user "$A" sh -c 'cd ~/.claude && ls -a; echo ---; cat CLAUDE.md skills/box-demo/SKILL.md agents/helper.md; echo ---; cat settings.json; echo ---; cat plugins/installed_plugins.json; echo ---; cat ~/.claude.json' 2>&1)"
expect "settings, CLAUDE.md, skills, agents and plugins are in the box's own ~/.claude" "$C" 'Host CLAUDE\.md marker' 'box-demo-skill marker' 'helper marker' '"ANTHROPIC_BASE_URL"' '"Bash\(ls:\*\)"' 'kept-hook'
expect "the plugins' paths point into the box's home" "$C" '"/home/hypernova/\.claude/plugins/cache/demo"'
expect "the host's MCP servers are merged into the box's ~/.claude.json" "$C" '"box-demo-mcp"' '"hasCompletedOnboarding": true'
expect "the box's own hooks, with its own secret" "$C" 'http://127\.0\.0\.1:47322/hooks/[A-Za-z0-9_-]{20,}'
refuse "never the host's hook secret, transcripts, credentials, history, todos, account or the rest of ~/.claude.json, and no bypass default with autonomy off" "$C" \
  'HOSTSECRET' 'NEVER-COPY' '\.credentials\.json' 'history\.jsonl' '^todos$' '^projects$' 'bypassPermissions'
expect "the box's user can't open /host-claude" "$(as_user "$A" ls /host-claude 2>&1 || true)" 'Permission denied'
refuse "nothing in the box's home names the host's secrets" "$(as_user "$A" grep -rlE 'HOSTSECRET|NEVER-COPY' /home/hypernova /work /tmp 2>/dev/null || true)" '.'

# The allowlist, as the box's user (and so as its Claude Code).
expect "an allowed host answers (api.github.com)" "$(as_user "$A" curl -s --max-time 8 -o /dev/null -w '%{http_code}' https://api.github.com/zen || true)" '^200$'
expect "Anthropic's API is reachable" "$(as_user "$A" curl -s --max-time 8 -o /dev/null -w '%{http_code}' https://api.anthropic.com/ || true)" '^[1-5][0-9][0-9]$'
refuse "a host that isn't allowed is refused (example.com)" "$(as_user "$A" curl -s --max-time 8 -o /dev/null -w '%{http_code}' https://example.com 2>/dev/null || true)" '^[1-5]'
GW="$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.Gateway}}{{end}}' "$A")"
refuse "the host's own network is refused ($GW, the host's side of the bridge)" "$(as_user "$A" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$GW:47322/" 2>/dev/null || true)" '^[1-5]'
expect "the box's user can't change the firewall" "$(as_user "$A" iptables -F 2>&1 || true)" 'denied|not permitted|must be root'
expect "the daemon's processes have no capabilities and can't gain any" "$(docker exec "$A" sh -c 'grep -E "^(CapEff|CapBnd|NoNewPrivs)" /proc/$(pgrep -u hypernova -f "cli/hypernova.ts run" | head -n 1)/status')" 'CapEff:\s+0000000000000000' 'CapBnd:\s+0000000000000000' 'NoNewPrivs:\s+1'
expect "the published LAN port answers from the host, through the firewall" "$(curl -sk --max-time 5 "https://127.0.0.1:$PORT/v1/health" || true)" '"ok":true'
expect "the local route is on" "$(as_user "$A" hypernova status 2>&1)" 'Local route +port'

# A session in /work, against the fake provider: it stops to ask, and nothing runs.
fake_provider "$A"
TOKEN_A="$(pair_phone "$A" || true)"
if [ -n "$TOKEN_A" ]; then ok "a stand-in phone pairs"; else bad "pairing failed"; fi
logs_until "$A" 'Paired with Box test phone' && ok "the pairing in the log ends once a phone pairs" || bad "the log's pairing didn't see the phone" "$(docker logs "$A" 2>&1 | tail -5)"
expect "the projects folder is /work" "$(as_user "$A" curl -fsS -H "authorization: Bearer $TOKEN_A" http://127.0.0.1:47321/v1/snapshot | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["mac"]["projectsRoot"], d["lan"]["addresses"], d["lan"]["port"])')" "^/work \['192\.168\.50\.5'\] $PORT$"
SID_A="$(start_session "$A" "$TOKEN_A" || true)"
v=""
for _ in $(seq 1 90); do v="$(session_view "$A" "$TOKEN_A" "$SID_A" 2>/dev/null || true)"; case "$v" in needs_you*|idle*) break ;; esac; sleep 1; done
expect "autonomy off: the session in /work stops to ask before running a command" "$v" '^needs_you default$'
refuse "and the command didn't run" "$(as_user "$A" ls /work 2>&1)" 'ran-without-asking'
expect "its transcript is in the box's own ~/.claude" "$(as_user "$A" ls /home/hypernova/.claude/projects/-work/ 2>&1)" "$SID_A\.jsonl"

# ── Box B: autonomy on ─────────────────────────────────────────────────────
echo "Box B: autonomy on"
box b --cap-add NET_ADMIN -e HYPERNOVA_BOX_AUTONOMOUS=1
B="$BOXN"
up "$B" && ok "box B's daemon answers" || bad "box B didn't come up" "$(docker logs "$B" 2>&1 | tail -30)"
logs_until "$B" 'HYPERNOVA_ADVERTISE isn.t set' || true
expect "the log says autonomy is on" "$(docker logs "$B" 2>&1)" 'box: autonomy: ON' 'HYPERNOVA_ADVERTISE isn.t set'
expect "bypass is the box's default, its warning accepted" "$(as_user "$B" cat /home/hypernova/.claude/settings.json)" '"defaultMode": "bypassPermissions"' '"skipDangerousModePermissionPrompt": true'
fake_provider "$B"
TOKEN_B="$(pair_phone "$B" || true)"
SID_B="$(start_session "$B" "$TOKEN_B" || true)"
for _ in $(seq 1 90); do as_user "$B" test -e /work/ran-without-asking && break; sleep 1; done
expect "autonomy on: the session ran its command without asking, though the phone named Ask" "$(as_user "$B" ls /work 2>&1)" '^ran-without-asking$'
for _ in $(seq 1 30); do v="$(session_view "$B" "$TOKEN_B" "$SID_B" 2>/dev/null || true)"; case "$v" in idle*) break ;; esac; sleep 1; done
expect "and the phone sees it in Bypass" "$v" 'bypassPermissions'
refuse "no approval waited" "$(as_user "$B" curl -fsS -H "authorization: Bearer $TOKEN_B" http://127.0.0.1:47321/v1/snapshot | python3 -c 'import json,sys; print(len(json.load(sys.stdin)["approvals"]))')" '^[1-9]'

# ── Isolation from the host ───────────────────────────────────────────────
HOST_SESSIONS_AFTER="$(ls "$HOME/.claude/sessions" 2>/dev/null | sort || true)"
new_host="$(comm -13 <(printf '%s\n' "$HOST_SESSIONS_BEFORE") <(printf '%s\n' "$HOST_SESSIONS_AFTER") || true)"
box_pids="$(for n in "$A" "$B"; do docker top "$n" -eo pid,args 2>/dev/null | awk '/claude/ {print $1}'; done | sort -u)"
clash=""
for p in $box_pids; do printf '%s\n' "$new_host" | grep -qx "$p.json" && clash="$clash $p"; done
[ -z "$clash" ] && ok "the host's Claude Code registered none of the boxes' processes" || bad "the host's registry has the boxes' processes:$clash"
leaked="$(for s in "$SID_A" "$SID_B"; do [ -n "$s" ] && find "$HOME/.claude/projects" -maxdepth 2 -name "$s*" 2>/dev/null; done; find "$HOME/.claude/projects" -maxdepth 1 -name '-work' 2>/dev/null)"
[ -z "$leaked" ] && ok "no transcript of the boxes' sessions in the host's ~/.claude" || bad "the host has the boxes' transcripts" "$leaked"

# ── Without NET_ADMIN, offline, and open ───────────────────────────────────
echo "The other ways to run it"
box nocap
N="$BOXN"
for _ in $(seq 1 30); do [ "$(docker inspect -f '{{.State.Running}}' "$N")" = false ] && break; sleep 1; done
expect "without NET_ADMIN the box refuses to start, saying why" "$(docker inspect -f '{{.State.Running}} {{.State.ExitCode}}' "$N"; docker logs "$N" 2>&1)" '^false 1' 'won.t start\. Run it with --cap-add NET_ADMIN'
box open -e HYPERNOVA_BOX_NETWORK=open
O="$BOXN"
up "$O" && ok "HYPERNOVA_BOX_NETWORK=open starts without NET_ADMIN" || bad "the open box didn't start" "$(docker logs "$O" 2>&1 | tail -20)"
expect "and reaches what the allowlist refuses" "$(as_user "$O" curl -s --max-time 8 -o /dev/null -w '%{http_code}' https://example.com || true)" '^[23][0-9][0-9]$'
expect "and says so" "$(docker logs "$O" 2>&1)" 'network: open'
box offline --cap-add NET_ADMIN --network none
F="$BOXN"
up "$F" && ok "offline, the box still starts" || bad "the offline box didn't start" "$(docker logs "$F" 2>&1 | tail -20)"
expect "and its log says Claude Code couldn't update, and which one runs" "$(docker logs "$F" 2>&1)" 'Claude Code couldn.t update \(exit [0-9]+, offline\?\): running the installed [0-9]+\.'

# An older Claude Code is brought up to the newest at the next start.
OLD="${HYPERNOVA_BOX_E2E_OLD_CLAUDE:-2.1.300}"
as_user "$B" claude install "$OLD" --force >/dev/null 2>&1 || true
had="$(as_user "$B" claude --version 2>/dev/null | awk '{print $1}')"
docker restart -t 5 "$B" >/dev/null
up "$B" || true
logs_until "$B" "Claude Code updated: $had" || true
expect "after a restart an older Claude Code ($had) is updated to the newest" "$(docker logs "$B" 2>&1 | grep 'box: Claude Code')" "box: Claude Code updated: $OLD → [0-9]+\."

echo
echo "$PASS passed, $FAIL failed."
[ "$FAIL" -eq 0 ]
