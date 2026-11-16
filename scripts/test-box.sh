#!/usr/bin/env bash
# The box end to end (Dockerfile.box; docs/LINUX.md, "The box"), with no real login and no model:
# builds the image, makes a stand-in for the host's ~/.claude and ~/.claude.json in a temporary
# folder, and runs throwaway boxes from it with a fake token. Checks the configuration carried over
# (what's in and what never is), Claude Code's update at start (and offline), the network: by default
# (internet) a public site answers while a private address, the host's published port, another
# container and a DNS server that isn't the container's are refused by the box's own firewall (its
# reject rules count each try; an open box reaches the same targets, so they do answer), on Docker's
# default bridge and on a network of its own as Compose makes; the allowlist mode as before (an
# allowed host, a refused one, the host's own network); an unknown mode refusing to start; the
# published LAN port from the host, the pairing code and address in `docker logs`, autonomy off (the
# session asks) and on (it doesn't), with a "[Hypernova test]" session in /work against the
# repository's fake provider, and that the host's own Claude Code got nothing of the box's (by file
# names only: no file of the host's is read).
#
#   scripts/test-box.sh [--no-build] [--keep]
#
# Names: HYPERNOVA_BOX_E2E_IMAGE (default hypernova-box-e2e) and HYPERNOVA_BOX_E2E_PREFIX (default
# hypernova-box-e2e) for its containers, volumes and its one network; HYPERNOVA_BOX_E2E_PORT (default
# 47334), the host port box A's LAN listener is published on, on 127.0.0.1 only, and the next two
# for box B's (on 127.0.0.1) and for a stand-in service published on the default bridge's gateway
# address only. Everything it made is removed afterwards, unless --keep.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
IMAGE="${HYPERNOVA_BOX_E2E_IMAGE:-hypernova-box-e2e}"
PREFIX="${HYPERNOVA_BOX_E2E_PREFIX:-hypernova-box-e2e}"
PORT="${HYPERNOVA_BOX_E2E_PORT:-47334}"
TPORT=$((PORT + 1)) PORT_B=$((PORT + 2))
NET="$PREFIX-net"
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
# The packets the box's firewall has refused so far (its REJECT rules' counts).
rejects() { docker exec "$1" iptables -nvxL OUTPUT 2>/dev/null | awk '$3 == "REJECT" { s += $1 } END { print s + 0 }'; }
# blocked <box> <what> <command…>: run as the box's user, the command gets no answer, and the box's own
# firewall counted the try, so it wasn't merely nothing listening there.
blocked() {
  local n="$1" what="$2" before after out
  shift 2
  before="$(rejects "$n")"
  out="$(as_user "$n" "$@" 2>&1 || true)"
  after="$(rejects "$n")"
  if [ "$after" -gt "$before" ] && ! printf '%s' "$out" | grep -qE '^[1-5][0-9][0-9]$|NOERROR'; then ok "$what"; else bad "$what (the firewall's rejects: $before, then $after)" "$out"; fi
}
code() { as_user "$1" curl -s --max-time "${3:-8}" -o /dev/null -w '%{http_code}' "$2" 2>/dev/null || true; }

TMP="$(mktemp -d)"
NAMES=()
VOLS=()
NETS=()
cleanup() {
  if [ "$KEEP" -eq 1 ]; then echo "Kept: ${NAMES[*]} (volumes ${VOLS[*]}, networks ${NETS[*]}), $TMP"; return; fi
  for n in "${NAMES[@]}"; do docker rm -f "$n" >/dev/null 2>&1 || true; done
  for v in "${VOLS[@]}"; do docker volume rm "$v" >/dev/null 2>&1 || true; done
  for w in "${NETS[@]}"; do docker network rm "$w" >/dev/null 2>&1 || true; done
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

# ── A stand-in service the boxes mustn't reach ─────────────────────────────
# A web server in a container, published on the default bridge's gateway address only (the host's
# side of the bridge, a private address; nothing on the LAN): the host's published port is
# $BRIDGE_GW:$TPORT and the other container is $TIP:8000. The open box below shows both answer.
BRIDGE_GW="$(docker network inspect bridge -f '{{range .IPAM.Config}}{{.Gateway}}{{end}}')"
TARGET="$PREFIX-target"
NAMES+=("$TARGET")
docker run -d --name "$TARGET" --user 1000 --entrypoint python3 -p "$BRIDGE_GW:$TPORT:8000" "$IMAGE" -m http.server 8000 -d /tmp >/dev/null
TIP="$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$TARGET")"

# ── Box A: the default (internet, autonomy off) ────────────────────────────
echo "Box A: the default network (internet), autonomy off"
box a --cap-add NET_ADMIN -p "127.0.0.1:$PORT:47323" -e "HYPERNOVA_ADVERTISE=192.168.50.5:$PORT"
A="$BOXN"
if up "$A"; then ok "the box's daemon answers"; else bad "the box's daemon didn't come up" "$(docker logs "$A" 2>&1 | tail -30)"; fi
logs_until "$A" 'pairing \(no phone yet\)' && logs_until "$A" 'It works once' || true
LOG="$(docker logs "$A" 2>&1)"
expect "the log: the internet firewall, the configuration carried over, Claude Code's version, autonomy off" "$LOG" \
  'box: firewall: internet on: public addresses open; .*the gateway [0-9.]+ refused, example\.com reachable' \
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

# The default network, as the box's user (and so as its Claude Code).
expect "a public HTTPS site answers (example.com)" "$(code "$A" https://example.com)" '^[23][0-9][0-9]$'
expect "Anthropic's API is reachable" "$(code "$A" https://api.anthropic.com/)" '^[1-5][0-9][0-9]$'
GW="$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.Gateway}}{{end}}' "$A")"
blocked "$A" "a private address on the host's side is refused, at the host's published port ($GW:$TPORT)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$GW:$TPORT/"
blocked "$A" "another container's address is refused ($TIP:8000)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$TIP:8000/"
blocked "$A" "a LAN address is refused (192.168.0.1)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' http://192.168.0.1/
blocked "$A" "a link-local address is refused (169.254.169.254, a cloud's metadata service)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' http://169.254.169.254/
ALT_DNS="$(for s in 9.9.9.9 8.8.8.8 1.0.0.1 1.1.1.1; do docker exec "$A" grep -qx "nameserver $s" /etc/resolv.conf || { echo "$s"; break; }; done)"
blocked "$A" "DNS to a server that isn't the container's is refused ($ALT_DNS)" dig +time=3 +tries=1 "@$ALT_DNS" example.com
expect "the container's own resolver answers" "$(as_user "$A" dig +short +time=3 +tries=2 example.com 2>&1 || true)" '^[0-9]+(\.[0-9]+){3}$'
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

# ── Box B: the allowlist, autonomy on ──────────────────────────────────────
echo "Box B: HYPERNOVA_BOX_NETWORK=allowlist, autonomy on"
box b --cap-add NET_ADMIN -e HYPERNOVA_BOX_NETWORK=allowlist -e HYPERNOVA_BOX_AUTONOMOUS=1 -p "127.0.0.1:$PORT_B:47323"
B="$BOXN"
up "$B" && ok "box B's daemon answers" || bad "box B didn't come up" "$(docker logs "$B" 2>&1 | tail -30)"
logs_until "$B" 'HYPERNOVA_ADVERTISE isn.t set' || true
expect "the log says the allowlist and autonomy are on" "$(docker logs "$B" 2>&1)" \
  'box: firewall: allowlist on: .*example\.com refused, api\.github\.com reachable' 'box: autonomy: ON' 'HYPERNOVA_ADVERTISE isn.t set'
expect "allowlist: an allowed host answers (api.github.com)" "$(code "$B" https://api.github.com/zen)" '^200$'
expect "allowlist: Anthropic's API is reachable" "$(code "$B" https://api.anthropic.com/)" '^[1-5][0-9][0-9]$'
blocked "$B" "allowlist: a host that isn't allowed is refused (example.com)" curl -s --max-time 8 -o /dev/null -w '%{http_code}' https://example.com
blocked "$B" "allowlist: the host's own network is refused ($GW:$TPORT)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$GW:$TPORT/"
blocked "$B" "allowlist: another container's address is refused ($TIP:8000)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$TIP:8000/"
expect "allowlist: the published LAN port answers from the host, through the firewall" "$(curl -sk --max-time 5 "https://127.0.0.1:$PORT_B/v1/health" || true)" '"ok":true'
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
expect "without NET_ADMIN the box refuses to start, saying why" "$(docker inspect -f '{{.State.Running}} {{.State.ExitCode}}' "$N"; docker logs "$N" 2>&1)" '^false 1' 'firewall \(internet\) couldn.t be set up, so the box won.t start\. Run it with --cap-add NET_ADMIN'
box badmode --cap-add NET_ADMIN -e HYPERNOVA_BOX_NETWORK=everything
U="$BOXN"
for _ in $(seq 1 30); do [ "$(docker inspect -f '{{.State.Running}}' "$U")" = false ] && break; sleep 1; done
expect "an unknown HYPERNOVA_BOX_NETWORK refuses to start, saying which there are" "$(docker inspect -f '{{.State.Running}} {{.State.ExitCode}}' "$U"; docker logs "$U" 2>&1)" '^false 2' 'HYPERNOVA_BOX_NETWORK is internet \(the default\), allowlist or open, not everything, so the box won.t start'
box open -e HYPERNOVA_BOX_NETWORK=open
O="$BOXN"
up "$O" && ok "HYPERNOVA_BOX_NETWORK=open starts without NET_ADMIN" || bad "the open box didn't start" "$(docker logs "$O" 2>&1 | tail -20)"
expect "and says so" "$(docker logs "$O" 2>&1)" 'network: open'
expect "and reaches what the allowlist refuses (example.com)" "$(code "$O" https://example.com)" '^[23][0-9][0-9]$'
expect "and, with no firewall, the host's published port answers ($GW:$TPORT), so refusing it above was the firewall" "$(code "$O" "http://$GW:$TPORT/" 5)" '^200$'
expect "and so does the other container ($TIP:8000)" "$(code "$O" "http://$TIP:8000/" 5)" '^200$'
box offline --cap-add NET_ADMIN --network none
F="$BOXN"
up "$F" && ok "offline, the box still starts" || bad "the offline box didn't start" "$(docker logs "$F" 2>&1 | tail -20)"
expect "and its firewall says there's no gateway" "$(docker logs "$F" 2>&1)" 'box: firewall: internet on: .*no gateway \(no network\?\), example\.com not reachable'
expect "and its log says Claude Code couldn't update, and which one runs" "$(docker logs "$F" 2>&1)" 'Claude Code couldn.t update \(exit [0-9]+, offline\?\): running the installed [0-9]+\.'

# On a network of its own, as Compose makes one: Docker's resolver at 127.0.0.11.
docker network create "$NET" >/dev/null
NETS+=("$NET")
box net --cap-add NET_ADMIN --network "$NET"
W="$BOXN"
up "$W" && ok "on a network of its own, the box starts" || bad "the box on its own network didn't start" "$(docker logs "$W" 2>&1 | tail -20)"
expect "its firewall allows DNS only to Docker's resolver" "$(docker logs "$W" 2>&1)" 'box: firewall: internet on: .*DNS only to 127\.0\.0\.11;'
expect "names resolve" "$(as_user "$W" dig +short +time=3 +tries=2 example.com 2>&1 || true)" '^[0-9]+(\.[0-9]+){3}$'
expect "a public HTTPS site answers (example.com)" "$(code "$W" https://example.com)" '^[23][0-9][0-9]$'
WGW="$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.Gateway}}{{end}}' "$W")"
blocked "$W" "its gateway is refused ($WGW:$TPORT)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$WGW:$TPORT/"
blocked "$W" "the default bridge's published port is refused ($GW:$TPORT)" curl -s --max-time 5 -o /dev/null -w '%{http_code}' "http://$GW:$TPORT/"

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
