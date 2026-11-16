# Helpers for the end-to-end test scripts (sourced, never run; bash 4.4+).
#
# Results: tl_pass, tl_fail, tl_has, tl_lacks, tl_end, plus tl_json and
# tl_json_keys for reading answers. A rented server in a container:
# tl_vps_image, tl_vps_start, tl_vps_booted, tl_vps_ip, tl_vps_done, and
# helpers to run things in it. Every function is safe under
# `set -euo pipefail`: a failed check is counted, it never stops the caller.
# Sourcing only defines functions and zeroes the counters.

TL_PASSED=0
TL_FAILED=0

# ------------------------------------------------------------------ results

tl_pass() {
  TL_PASSED=$((TL_PASSED + 1))
  printf '  \033[32m✓\033[0m %s\n' "$*"
}

# tl_fail <words> [<details>]: the details' last 40 lines, indented.
tl_fail() {
  TL_FAILED=$((TL_FAILED + 1))
  printf '  \033[31m✗\033[0m %s\n' "${1:-}"
  if [[ -n ${2:-} ]]; then
    printf '%s\n' "$2" | tail -n 40 | sed 's/^/      /' || true
  fi
  return 0
}

# tl_has <words> <text> <pattern>...: every pattern (ERE) somewhere in the text.
tl_has() {
  local words=${1:-} text=${2:-} pattern missing=''
  shift 2 || shift $#
  for pattern in "$@"; do
    if ! grep -Eq -e "$pattern" <<<"$text"; then
      missing+=" [$pattern]"
    fi
  done
  if [[ -z $missing ]]; then
    tl_pass "$words"
  else
    tl_fail "$words: missing$missing" "$text"
  fi
  return 0
}

# tl_lacks <words> <text> <pattern>: the pattern nowhere in the text.
tl_lacks() {
  local words=${1:-} text=${2:-} pattern=${3:-}
  if grep -Eq -e "$pattern" <<<"$text"; then
    tl_fail "$words: found [$pattern]" "$text"
  else
    tl_pass "$words"
  fi
  return 0
}

tl_end() {
  printf '\n%d passed, %d failed.\n' "$TL_PASSED" "$TL_FAILED"
  ((TL_FAILED == 0))
}

# tl_json <path> < document: the value at a dotted path (array items by
# index). Strings as they are, everything else as compact JSON.
tl_json() {
  _tl_json_py value "${1:-}"
}

# tl_json_keys <path> < document: an object's keys, sorted, space-separated.
tl_json_keys() {
  _tl_json_py keys "${1:-}"
}

_tl_json_py() {
  python3 -c '
import json, sys
mode, path = sys.argv[1], sys.argv[2]
try:
    v = json.loads(sys.stdin.buffer.read())
except ValueError:
    sys.exit(1)
for part in path.split(".") if path else []:
    if isinstance(v, dict) and part in v:
        v = v[part]
    elif isinstance(v, list) and part.isdigit() and int(part) < len(v):
        v = v[int(part)]
    else:
        sys.exit(1)
if mode == "keys":
    if not isinstance(v, dict):
        sys.exit(1)
    s = " ".join(sorted(v))
elif isinstance(v, str):
    s = v
else:
    s = json.dumps(v, separators=(",", ":"), ensure_ascii=False)
sys.stdout.buffer.write(s.encode("utf-8") + b"\n")
' "$@"
}

# ---------------------------------------------------- a server in a container

# tl_vps_image <tag> <base image> <user> [<package>...]
tl_vps_image() {
  local tag=$1 base=$2 user=$3 rc=0
  shift 3
  local packages="systemd systemd-sysv dbus dbus-user-session libpam-systemd sudo${*:+ $*}"
  local dockerfile
  dockerfile="FROM $base
ARG DEBIAN_FRONTEND=noninteractive
ENV PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
RUN apt-get update \\
 && apt-get install -y --no-install-recommends $packages \\
 && rm -rf /var/lib/apt/lists/*
RUN useradd --create-home --shell /bin/bash $user \\
 && echo '$user ALL=(ALL:ALL) NOPASSWD:ALL' > /etc/sudoers.d/$user \\
 && chmod 0440 /etc/sudoers.d/$user
STOPSIGNAL SIGRTMIN+3
CMD [\"/sbin/init\"]"
  docker build -t "$tag" - <<<"$dockerfile" >/dev/null 2>&1 || rc=$?
  return "$rc"
}

# tl_vps_start <tag> <container> <hostname> <user>: systemd as PID 1 in a
# cgroup namespace of its own; nothing published, no host folders.
tl_vps_start() {
  TL_BOX=$2
  TL_USER=$4
  local rc=0
  docker run -d --name "$2" --hostname "$3" --privileged --cgroupns=private \
    --tmpfs /run --tmpfs /run/lock "$1" >/dev/null || rc=$?
  return "$rc"
}

# tl_vps_booted [<seconds>]: waits for systemd to be running or degraded.
tl_vps_booted() {
  local tries=${1:-90} i answer
  TL_BOOT_STATE=''
  for ((i = 1; i <= tries || i == 1; i++)); do
    answer=$(docker exec "${TL_BOX:-}" systemctl is-system-running 2>/dev/null) || true
    answer=${answer//[$'\r\n\t ']/}
    if [[ -n $answer ]]; then TL_BOOT_STATE=$answer; fi
    case $answer in running | degraded) return 0 ;; esac
    if ((i < tries)); then sleep 1; fi
  done
  return 1
}

tl_vps_ip() {
  local out rc=0
  out=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' "${TL_BOX:-}") || rc=$?
  out=${out%% *}
  [[ -n $out ]] && printf '%s\n' "$out"
  if ((rc == 0)) && [[ -z $out ]]; then rc=1; fi
  return "$rc"
}

tl_vps_done() {
  if [[ -z ${TL_BOX:-} ]]; then return 0; fi
  if [[ ${TL_KEEP:-} == 1 ]]; then
    printf 'Kept: docker exec -it -u %s %s bash\n' "${TL_USER:-root}" "$TL_BOX"
  else
    docker rm -f "$TL_BOX" >/dev/null 2>&1 || true
  fi
  return 0
}

tl_root() {
  docker exec -u root "${TL_BOX:-}" "$@"
}

# tl_user <command>...: as TL_USER in its home, no login session.
tl_user() {
  docker exec -u "${TL_USER:-}" -w "/home/${TL_USER:-}" -e "HOME=/home/${TL_USER:-}" "${TL_BOX:-}" "$@"
}

tl_user_systemctl() {
  local uid
  uid=$(docker exec "${TL_BOX:-}" id -u "${TL_USER:-}" 2>/dev/null) || return 1
  uid=${uid//[$'\r\n ']/}
  docker exec -u "${TL_USER:-}" -w "/home/${TL_USER:-}" -e "HOME=/home/${TL_USER:-}" \
    -e "XDG_RUNTIME_DIR=/run/user/$uid" "${TL_BOX:-}" systemctl --user "$@"
}

tl_service_pid() {
  local pid
  pid=$(tl_user_systemctl show hypernova.service --property=MainPID --value 2>/dev/null) || pid=''
  pid=${pid//$'\r'/}
  if [[ -n $pid ]]; then printf '%s\n' "$pid"; fi
  return 0
}

# tl_alive <pid>: the process exists in the container (no signal sent).
tl_alive() {
  [[ ${1:-} =~ ^[0-9]+$ ]] || return 1
  docker exec "${TL_BOX:-}" test -d "/proc/$1" >/dev/null 2>&1
}

tl_health() {
  local body
  body=$(docker exec "${TL_BOX:-}" curl -fsS --max-time 2 "http://127.0.0.1:${1:-}/v1/health" 2>/dev/null) || body=''
  if [[ -n $body ]]; then printf '%s\n' "$body"; fi
  return 0
}

# tl_wait_health [<seconds>]: both daemon ports, 47321 and 47322.
tl_wait_health() {
  local tries=${1:-60} i
  for ((i = 1; i <= tries || i == 1; i++)); do
    if [[ -n $(tl_health 47321) && -n $(tl_health 47322) ]]; then return 0; fi
    if ((i < tries)); then sleep 1; fi
  done
  return 1
}

# tl_fake_claude <version> <seconds>: the stand-in for Claude Code at
# ~/.local/bin/claude, written as the user so the folders are theirs.
tl_fake_claude() {
  local user=${TL_USER:-}
  _tl_fake_claude_sh "$1" "$2" | docker exec -i -u "$user" -e "HOME=/home/$user" "${TL_BOX:-}" \
    sh -c 'mkdir -p "$1" && cat >"$1/claude" && chmod 755 "$1/claude"' sh "/home/$user/.local/bin"
}

_tl_fake_claude_sh() {
  cat <<EOF
#!/bin/sh
# Stand-in for Claude Code, written by the end-to-end tests. It is not the
# real one: it answers --version and auth, and for a session writes the
# record Claude Code keeps, says what it got, and waits.
case "\${1:-}" in
  --version) echo '$1 (stand-in)'; exit 0 ;;
  auth) echo '{"loggedIn":false}'; exit 1 ;;
esac
sid=''
want=''
for a in "\$@"; do
  if [ -n "\$want" ]; then sid=\$a; want=''; fi
  if [ "\$a" = --session-id ]; then want=1; fi
done
if [ -z "\$sid" ]; then exit 0; fi
esc() { printf '%s' "\$1" | sed 's/\\\\/\\\\\\\\/g; s/"/\\\\"/g'; }
now=\$(date +%s%3N 2>/dev/null)
case \$now in '' | *[!0-9]*) now=\$((\$(date +%s) * 1000)) ;; esac
mkdir -p "\$HOME/.claude/sessions"
printf '{"pid":%s,"sessionId":"%s","cwd":"%s","startedAt":%s,"kind":"interactive","status":"idle"}\n' \\
  "\$\$" "\$(esc "\$sid")" "\$(esc "\$(pwd)")" "\$now" >"\$HOME/.claude/sessions/\$\$.json"
echo "pretend-claude here, args: \$*"
exec sleep $2
EOF
}

# tl_holder_screen <container> <user> <daemon folder> <node>: what the first
# holder's terminal shows. <node> is Node.js itself, or a node-path file
# naming it. Never fails: prints the error instead.
tl_holder_screen() {
  local out
  out=$(docker exec -u "$2" -w "$3" -e "HOME=/home/$2" -e "TL_PROBE_JS=$(_tl_probe_js)" "$1" \
    sh -c 'n=$1; case $n in *node-path) n=$(cat "$n") || exit 1 ;; esac
      exec "$n" --no-warnings --input-type=module -e "$TL_PROBE_JS"' sh "$4" 2>&1) || true
  printf '%s\n' "$out"
  return 0
}

# The probe: hello, then screen, to the first holder in TERMS; gives up
# after 5 s. Run from the daemon folder.
_tl_probe_js() {
  cat <<'EOF'
import { readdirSync } from "node:fs";
import { createConnection } from "node:net";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

const fail = (why) => { process.stderr.write(`holder screen: ${why}\n`); process.exit(2); };
setTimeout(() => fail("no answer within 5 s"), 5000);

try {
  const link = await import(pathToFileURL(join(process.cwd(), "src", "term-link.ts")).href);
  const files = readdirSync(link.TERMS).filter((f) => f.endsWith(".json")).sort();
  if (files.length === 0) fail(`no holder in ${link.TERMS}`);
  const sock = createConnection(link.sockPath(files[0].slice(0, -5)));
  const frames = new link.Frames((type, payload) => {
    if (type !== link.MSG) return;
    let m;
    try { m = JSON.parse(payload.toString("utf8")); } catch { return; }
    if (m.t === "hello") sock.write(link.msg({ t: "screen" }));
    else if (m.t === "screen") {
      process.stdout.write(`${m.text ?? ""}\n`, () => process.exit(0));
    }
  });
  sock.on("connect", () => sock.write(link.msg({ t: "hello", v: 1, role: "control" })));
  sock.on("data", (b) => frames.push(b));
  sock.on("error", (e) => fail(e.message));
  sock.on("close", () => fail("the holder hung up"));
} catch (e) {
  fail(e && e.message ? e.message : String(e));
}
EOF
}
