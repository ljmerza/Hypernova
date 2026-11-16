#!/usr/bin/env bash
# Modified by Leonardo Merza, 2026. See NOTICE.
# End-to-end test of the Linux install on a fresh Ubuntu 24.04 server with
# systemd, in a Docker container: the install script, the per-user service
# with lingering, then a crash, a restart, an update, a reboot and the
# uninstall, checked the way an owner would see them.
#
#   scripts/test-linux-systemd.sh [--keep]
#
# --keep leaves the container running at the end. Needs Docker (privileged
# containers). Image: $HYPERNOVA_SYSTEMD_IMAGE (default hypernova-systemd-test,
# kept as a cache); container: $HYPERNOVA_SYSTEMD_PREFIX-<pid>, removed at the end.
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/.." && pwd)

KEEP=0
for arg in "$@"; do
  case $arg in
    --keep) KEEP=1 ;;
    *)
      echo "test-linux-systemd.sh: unknown option $arg" >&2
      exit 2
      ;;
  esac
done

# shellcheck source=test-lib.sh
source "$HERE/test-lib.sh"
TL_KEEP=$KEEP

IMAGE=${HYPERNOVA_SYSTEMD_IMAGE:-hypernova-systemd-test}
BOX=${HYPERNOVA_SYSTEMD_PREFIX:-hypernova-systemd}-$$
VPS_USER=kit
VPS_HOST=nova-vps
CLAUDE_VERSION=2.7.31
WORD=marmalade

H=/home/$VPS_USER
DATA=$H/.local/share/hypernova
HN=$H/.local/bin/hypernova
SETTINGS='{"releaseCheck":false,"autoUpdate":false,"claudeAgents":false}'

trap 'tl_vps_done' EXIT
trap 'exit 130' INT TERM

step() { printf '\n▸ %s\n' "$*"; }
# re <text>: the text as an extended regular expression matching itself.
re() { printf '%s' "$1" | sed 's/[][\.*^$+?(){}|]/\\&/g'; }
# no_answer <url>: curl in the box can't connect to it (refused or timed out).
no_answer() {
  local rc=0
  tl_root curl -fsS --max-time 3 "$1" >/dev/null 2>&1 || rc=$?
  [[ $rc == 7 || $rc == 28 ]]
}
hn() { tl_user "$HN" "$@"; }
# wait_sessions <seconds>: waits for `hypernova status` to report one session
# in a shared terminal; leaves the last status in STATUS.
wait_sessions() {
  local i
  for ((i = 1; i <= $1; i++)); do
    STATUS=$(hn status 2>&1) || true
    if grep -Eq 'Sessions(.*[^0-9])?1 in shared terminals' <<<"$STATUS"; then return 0; fi
    if ((i < $1)); then sleep 1; fi
  done
  return 1
}
check_sessions() { # <words> [<extra details command>...]
  local words=$1
  shift
  if wait_sessions 10; then
    tl_pass "$words"
  else
    local more=''
    if (($#)); then more=$'\n'"$("$@" 2>&1 || true)"; fi
    tl_fail "$words: no Sessions line with \"1 in shared terminals\"" "$STATUS$more"
  fi
}
# The install script, run as the user without a login session: unpacks the
# archive first when asked to.
INSTALL='cd "$HOME" || exit 1
top=$(tar -tf "$1" 2>/dev/null | sed -n "s|^\./||; /./{s|/.*||;p;q;}")
if [ "$2" = unpack ]; then tar -xf "$1" || exit 1; fi
if [ -n "$top" ] && [ -f "$top/scripts/install-linux.sh" ]; then
  exec bash "$top/scripts/install-linux.sh" --yes
fi
exec bash scripts/install-linux.sh --yes'
install() { # unpack|again
  INSTALL_OUT=$(tl_user bash -c "$INSTALL" bash "$ARCHIVE" "$1" 2>&1) && INSTALL_RC=0 || INSTALL_RC=$?
}
screen() {
  local node
  node=$(tl_user cat "$DATA/node-path" 2>/dev/null) || node=''
  node=${node//[$'\r\n']/}
  SCREEN=$(tl_holder_screen "$BOX" "$VPS_USER" "$DATA/app/daemon" "${node:-$DATA/node-path}")
  # The terminal is 80 columns wide: the word may be wrapped across lines.
  SCREEN_JOINED=$SCREEN$'\n'$(tr -d '\n' <<<"$SCREEN")
}
check_screen() { # <words>
  screen
  tl_has "$1" "$SCREEN_JOINED" 'pretend-claude here, args: --session-id' "$WORD"
}

step "Boot: $BOX ($IMAGE, ubuntu:24.04)"
if tl_vps_image "$IMAGE" ubuntu:24.04 "$VPS_USER" ca-certificates curl; then
  tl_pass "image $IMAGE built"
else
  tl_fail "image $IMAGE couldn't be built"
fi
tl_vps_start "$IMAGE" "$BOX" "$VPS_HOST" "$VPS_USER" >/dev/null 2>&1 || true
if tl_vps_booted; then
  tl_pass "systemd is up ($TL_BOOT_STATE)"
else
  tl_fail "systemd didn't come up (last answer: ${TL_BOOT_STATE:-none})" \
    "$(tl_root systemctl --failed --no-pager 2>&1 || true)"
fi

step "The package"
ARCHIVE=''
PACKED=$(bash "$REPO/scripts/pack-linux.sh") && PACK_RC=0 || PACK_RC=$?
PACKED=$(tail -n 1 <<<"$PACKED")
if [[ $PACK_RC == 0 && -f $PACKED ]]; then
  ARCHIVE=$(basename "$PACKED")
  if docker cp "$PACKED" "$BOX:$H/" >/dev/null 2>&1 && tl_root chown "$VPS_USER:$VPS_USER" "$H/$ARCHIVE" >/dev/null 2>&1; then
    tl_pass "$ARCHIVE copied into $H, owned by $VPS_USER"
  else
    tl_fail "couldn't copy $ARCHIVE into the container"
  fi
else
  tl_fail "pack-linux.sh made no archive (status $PACK_RC)" "$PACKED"
fi

step "Before installing: a stand-in Claude Code, a project, settings"
prep=$(
  {
    tl_fake_claude "$CLAUDE_VERSION" 900 &&
      tl_user mkdir -p "$H/proj" &&
      tl_user sh -c 'mkdir -p "$1" && printf "%s" "$2" >"$1/settings.json"' sh "$DATA" "$SETTINGS"
  } 2>&1
) && tl_pass "stand-in Claude Code $CLAUDE_VERSION, ~/proj and settings.json in place" ||
  tl_fail "couldn't prepare the user's home" "$prep"

step "Install, as $VPS_USER, without a login session"
install unpack
if [[ $INSTALL_RC == 0 ]]; then
  tl_pass "install-linux.sh --yes exited 0"
else
  tl_fail "install-linux.sh --yes exited $INSTALL_RC" "$INSTALL_OUT"
fi
tl_has "the installer says what it did" "$INSTALL_OUT" \
  'Installing system packages: .*build-essential' \
  'Downloading Node\.js v24\.' \
  '✓ The daemon installed in ~/\.local/share/hypernova/app/daemon · shared terminals ready \(terminal module built\)' \
  "✓ Claude Code $(re "$CLAUDE_VERSION") · ~/\.local/bin/claude" \
  '✓ The service: hypernova\.service, running, starts at boot with nobody logged in' \
  '✓ Hooks and the status line in Claude Code’s settings; the claude function in ~/\.bashrc' \
  'Sign in to Claude: run `?claude`? once'
tl_lacks "the archive carries no macOS metadata" "$INSTALL_OUT" 'LIBARCHIVE|Ignoring unknown extended header'
tl_lacks "Anthropic's installer wasn't run (Claude Code was there)" "$INSTALL_OUT" 'claude\.ai/install\.sh \| bash'

step "Lingering"
linger=$(tl_root loginctl show-user "$VPS_USER" --property=Linger --value 2>&1) || true
linger=${linger//$'\r'/}
if [[ $linger == yes ]]; then
  tl_pass "lingering is on for $VPS_USER"
else
  tl_fail "lingering isn't on for $VPS_USER" "$linger"
fi

step "The unit file"
unit=$(tl_user cat "$H/.config/systemd/user/hypernova.service" 2>&1) || true
tl_has "hypernova.service runs the daemon with its own Node.js, restarts on failure" "$unit" \
  "^ExecStart=\"[^\"]*/hypernova/node/v24\.[^\"]*/bin/node\" .*\"$(re "$DATA")/app/daemon/src/main\.ts\"\$" \
  '^Restart=on-failure$' '^KillMode=process$' '^WantedBy=default\.target$'

step "Running, on loopback only"
tl_wait_health 30 || true
h1=$(tl_health 47321)
h2=$(tl_health 47322)
tl_has "phone API (47321) healthy, named after the host" "$h1" '"ok":true' "\"name\":\"$(re "$VPS_HOST")\""
tl_has "local API (47322) healthy" "$h2" '"ok":true'
ip=$(tl_vps_ip 2>/dev/null) || ip=''
if [[ -z $ip ]]; then
  tl_fail "no IP for the container"
elif no_answer "http://$ip:47321/v1/health"; then
  tl_pass "the phone API doesn't answer on the container's IP ($ip)"
else
  tl_fail "the phone API answers on $ip, or curl couldn't run" \
    "$(tl_root curl -sS --max-time 3 "http://$ip:47321/v1/health" 2>&1 || true)"
fi

step "hypernova status and doctor"
st=$(hn status 2>&1) || true
tl_has "status: the daemon runs as the service, starts at boot" "$st" \
  'Daemon +running \(pid [0-9]+\), hypernova\.service active, starts at boot'
doc=$(hn doctor 2>&1) || true
tl_has "doctor: service, lingering, loopback, terminals, Claude Code not signed in" "$doc" \
  '✓ hypernova\.service running \(pid [0-9]+\), starts at boot' \
  '✓ Lingering on: runs with nobody logged in' \
  '✓ Phone API and local API on loopback only' \
  '✓ Shared terminals: node-pty works' \
  '✗ Claude Code isn’t signed in\.' \
  'Run claude once on this server'

step "A crash: kill -9 the daemon"
pid1=$(tl_service_pid)
if [[ $pid1 =~ ^[1-9][0-9]*$ ]]; then
  tl_root kill -9 "$pid1" >/dev/null 2>&1 || true
  pid2=''
  for ((i = 1; i <= 30; i++)); do
    sleep 1
    p=$(tl_service_pid)
    if [[ $p =~ ^[1-9][0-9]*$ && $p != "$pid1" && -n $(tl_health 47321) ]]; then
      pid2=$p
      break
    fi
  done
  if [[ -n $pid2 ]]; then
    tl_pass "systemd brought the daemon back: pid $pid1, then $pid2"
  else
    tl_fail "the daemon didn't come back within 30 s of kill -9 $pid1" \
      "$(tl_user_systemctl status hypernova.service --no-pager 2>&1 || true)"
  fi
else
  tl_fail "no main pid for hypernova.service (got \"$pid1\")" \
    "$(tl_user_systemctl status hypernova.service --no-pager 2>&1 || true)"
fi
restarts=$(tl_user_systemctl show hypernova.service --property=NRestarts --value 2>&1) || true
restarts=${restarts//$'\r'/}
if [[ $restarts =~ ^[0-9]+$ ]] && ((restarts >= 1)); then
  tl_pass "systemd counted $restarts restart(s)"
else
  tl_fail "NRestarts isn't 1 or more" "$restarts"
fi

step "A session in a shared terminal"
token=$(tl_user cat "$DATA/admin-token" 2>/dev/null) || token=''
token=${token//[$'\r\n']/}
answer=$(tl_root curl -sS --max-time 15 -X POST \
  -H "authorization: Bearer $token" -H 'content-type: application/json' \
  -d "{\"projectPath\":\"$H/proj\",\"prompt\":\"$WORD\"}" \
  http://127.0.0.1:47321/v1/sessions 2>&1) || true
sid=$(tl_json session.id <<<"$answer" 2>/dev/null) || sid=''
if [[ -n $sid && $sid != null ]]; then
  tl_pass "POST /v1/sessions started session $sid"
else
  tl_fail "POST /v1/sessions gave no session.id" "$answer"
fi
holder=''
for ((i = 1; i <= 10; i++)); do
  holder=$(tl_user sh -c 'for f in "$1"/*.json; do [ -f "$f" ] && cat "$f"; break; done' sh "$DATA/terms" 2>/dev/null |
    tl_json pid 2>/dev/null) || holder=''
  if [[ $holder =~ ^[0-9]+$ ]]; then break; fi
  holder=''
  if ((i < 10)); then sleep 1; fi
done
if [[ -n $holder ]]; then
  tl_pass "a holder runs the session (pid $holder)"
else
  tl_fail "no holder in $DATA/terms within 10 s" "$(tl_user ls -la "$DATA/terms" 2>&1 || true)"
fi
cgroup=$(tl_root cat "/proc/${holder:-none}/cgroup" 2>&1) || true
tl_has "the holder is in the service's cgroup" "$cgroup" 'hypernova\.service'
check_screen "the holder's terminal shows the stand-in and the prompt"
check_sessions "status: 1 session in shared terminals"

step "A service restart"
if tl_user_systemctl restart hypernova.service >/dev/null 2>&1 && tl_wait_health 30; then
  tl_pass "hypernova.service restarted and answers"
else
  tl_fail "hypernova.service didn't come back from a restart" \
    "$(tl_user_systemctl status hypernova.service --no-pager 2>&1 || true)"
fi
if tl_alive "$holder"; then
  tl_pass "the holder (pid ${holder:-?}) outlived the restart"
else
  tl_fail "the holder (pid ${holder:-?}) is gone after the restart"
fi
check_sessions "status: the session is still in a shared terminal" hn logs -n 30

step "An update: the install script again"
install again
if [[ $INSTALL_RC == 0 ]]; then
  tl_pass "install-linux.sh --yes exited 0 again"
else
  tl_fail "install-linux.sh --yes exited $INSTALL_RC the second time" "$INSTALL_OUT"
fi
tl_has "the update reinstalled the daemon and the service" "$INSTALL_OUT" \
  '✓ The daemon installed in ~/\.local/share/hypernova/app/daemon' \
  '✓ The service: hypernova\.service, running'
tl_wait_health 30 || true
if tl_alive "$holder"; then
  tl_pass "the holder (pid ${holder:-?}) outlived the update"
else
  tl_fail "the holder (pid ${holder:-?}) is gone after the update"
fi
check_sessions "status: the session is still there after the update" hn logs -n 30
check_screen "the terminal still shows the stand-in and the prompt"

step "A reboot, with nobody logged in"
docker restart "$BOX" >/dev/null 2>&1 || true
if tl_vps_booted; then
  tl_pass "rebooted, systemd is up ($TL_BOOT_STATE)"
else
  tl_fail "systemd didn't come back after the reboot (last answer: ${TL_BOOT_STATE:-none})"
fi
if tl_wait_health 90; then
  tl_pass "the daemon answers after the reboot"
else
  tl_fail "the daemon doesn't answer after the reboot" "$(tl_root loginctl list-users 2>&1 || true)"
fi
sessions=$(tl_root loginctl list-sessions --no-legend 2>&1) && sessions_rc=0 || sessions_rc=$?
if [[ $sessions_rc != 0 ]]; then
  tl_fail "loginctl list-sessions failed" "$sessions"
else
  tl_lacks "nobody is logged in" "$sessions" "(^|[[:space:]])$(re "$VPS_USER")([[:space:]]|$)"
fi

step "Uninstall"
un=$(hn uninstall --yes 2>&1) && un_rc=0 || un_rc=$?
if [[ $un_rc == 0 ]]; then
  tl_pass "hypernova uninstall --yes exited 0"
else
  tl_fail "hypernova uninstall --yes exited $un_rc" "$un"
fi
tl_has "uninstall says what it removed and what stays" "$un" \
  '✓ hypernova\.service stopped and removed' \
  "Lingering stays on for $(re "$VPS_USER") .*sudo loginctl disable-linger $(re "$VPS_USER")"
sleep 1
if no_answer http://127.0.0.1:47322/v1/health; then
  tl_pass "the local API is gone"
else
  tl_fail "port 47322 still answers, or curl couldn't run" "$(tl_health 47322)"
fi
files=$(tl_user sh -c 'for f in "$@"; do
    if [ -e "$f" ] || [ -L "$f" ]; then echo "present $f"; else echo "absent $f"; fi
  done' sh .config/systemd/user/hypernova.service .local/bin/hypernova \
  .local/share/hypernova/app .local/share/hypernova/admin-token 2>&1) || true
tl_has "the program is gone, the admin token stays" "$files" \
  '^absent \.config/systemd/user/hypernova\.service$' \
  '^absent \.local/bin/hypernova$' \
  '^absent \.local/share/hypernova/app$' \
  '^present \.local/share/hypernova/admin-token$'
enabled=$(tl_user_systemctl is-enabled hypernova.service 2>&1) || true
tl_has "systemd no longer knows hypernova.service" "$enabled" 'not-found|No such file|does not exist'

tl_end
