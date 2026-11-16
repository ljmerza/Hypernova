#!/usr/bin/env bash
# Modified by Leonardo Merza, 2026. See NOTICE.
# End-to-end test of the product's own container image: builds it, starts it
# the documented way and checks from inside what an owner would use (status,
# doctor, the local route, pairing a stand-in phone, a shared terminal from
# the claude shell function, logs), that two containers share no identity,
# that a rebuilt image keeps the volume's identity and phones, the restart
# policy, and the uninstall.
#
#   scripts/test-linux-docker.sh [--no-build] [--no-claude] [--keep]
#
# --no-build uses the image as it is; --no-claude builds it without Claude
# Code; --keep leaves the last container running. Image: $HYPERNOVA_E2E_IMAGE
# (default hypernova-e2e, kept); containers, volumes and the derived image are
# named from $HYPERNOVA_E2E_PREFIX-<pid> and removed at the end.
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/.." && pwd)

BUILD=1
CLAUDE=yes
KEEP=0
for arg in "$@"; do
  case $arg in
    --no-build) BUILD=0 ;;
    --no-claude) CLAUDE=no ;;
    --keep) KEEP=1 ;;
    *)
      echo "test-linux-docker.sh: unknown option $arg" >&2
      exit 2
      ;;
  esac
done

# shellcheck source=test-lib.sh
source "$HERE/test-lib.sh"
TL_KEEP=$KEEP

IMAGE=${HYPERNOVA_E2E_IMAGE:-hypernova-e2e}
IMAGE_UP=$IMAGE-up
P=${HYPERNOVA_E2E_PREFIX:-hypernova-e2e}-$$
BOX_A=$P
BOX_B=$P-b
BOX_UP=$P-up
VOL_A=$P-home
VOL_B=$P-home-b
HOST=nova-box
HOST_B=nova-box-b
DEVICE='Kestrel Phone'
WORD=quillwort

H=/home/hypernova
DATA=$H/.local/share/hypernova
HN=/opt/hypernova/bin/hypernova

# The library's helpers work on the current container as the user hypernova.
TL_BOX=$BOX_A
TL_USER=hypernova

cleanup() {
  if [[ $KEEP == 1 ]]; then
    echo "Kept: docker exec -it -u hypernova $TL_BOX bash"
    return 0
  fi
  local c v
  for c in "$BOX_A" "$BOX_B" "$BOX_UP"; do docker rm -f "$c" >/dev/null 2>&1 || true; done
  for v in "$VOL_A" "$VOL_B"; do docker volume rm "$v" >/dev/null 2>&1 || true; done
  docker image rm "$IMAGE_UP" >/dev/null 2>&1 || true
  return 0
}
trap cleanup EXIT
trap 'exit 130' INT TERM

step() { printf '\n▸ %s\n' "$*"; }
re() { printf '%s' "$1" | sed 's/[][\.*^$+?(){}|]/\\&/g'; }
hn() { tl_user "$HN" "$@"; }
# no_answer <url>: curl in the box can't connect to it (refused or timed out).
no_answer() {
  local rc=0
  tl_user curl -sS --max-time 3 "$1" >/dev/null 2>&1 || rc=$?
  [[ $rc == 7 || $rc == 28 ]]
}
# start <container> <hostname> <volume> <image> [<docker run option>...]
start() {
  local name=$1 host=$2 vol=$3 image=$4
  shift 4
  docker run -d --name "$name" --hostname "$host" "$@" -v "$vol:$H" "$image" >/dev/null 2>&1
}
# wait_up <container> <seconds>: its port 47321 answers with "ok":true.
wait_up() {
  local TL_BOX=$1 i
  for ((i = 1; i <= $2; i++)); do
    if grep -q '"ok":true' <<<"$(tl_health 47321)"; then return 0; fi
    if ((i < $2)); then sleep 1; fi
  done
  return 1
}
# read_file <container> <path>: the file's content, or nothing.
read_file() {
  docker exec -u hypernova "$1" cat "$2" 2>/dev/null || true
}

if [[ $BUILD == 1 ]]; then
  step "The image: $IMAGE (Claude Code: $CLAUDE)"
  if docker build -q -t "$IMAGE" --build-arg "CLAUDE=$CLAUDE" "$REPO" >/dev/null 2>&1; then
    tl_pass "image $IMAGE built"
  else
    tl_fail "image $IMAGE couldn't be built (docker build -t $IMAGE --build-arg CLAUDE=$CLAUDE $REPO)"
  fi
fi

step "Start: $BOX_A"
if start "$BOX_A" "$HOST" "$VOL_A" "$IMAGE" --restart unless-stopped; then
  tl_pass "$BOX_A started"
else
  tl_fail "$BOX_A didn't start"
fi
IP=$(tl_vps_ip 2>/dev/null) || IP=''
echo "Container $BOX_A, IP ${IP:-unknown}"
IP_RE=$(re "${IP:-no-ip}")

step "Up"
wait_up "$BOX_A" 60 || true
tl_has "phone API (47321) healthy, named after the host" "$(tl_health 47321)" '"ok":true' "\"name\":\"$(re "$HOST")\""
tl_has "local API (47322) healthy" "$(tl_health 47322)" '"ok":true'
logs=$(docker logs "$BOX_A" 2>&1) || true
tl_has "the log starts with the daemon starting" "$(sed -n 1,5p <<<"$logs")" 'starting on linux'

step "What's in the image and what's in the volume"
st=$(hn status 2>&1) || true
tl_has "status: no local route until the owner turns it on" "$st" 'Local route +off'
tl_has "hypernova version" "$(hn version 2>&1 || true)" '^hypernova [0-9]'
listing=$(tl_user sh -c 'ls -d "$@" 2>&1' sh /opt/hypernova/app/daemon/src/main.ts \
  "$DATA/daemon.json" "$DATA/admin-token" "$DATA/app" 2>&1) || true
tl_has "the daemon in the image; identity in the volume, no app copy there" "$listing" \
  '^/opt/hypernova/app/daemon/src/main\.ts$' \
  "^$(re "$DATA")/daemon\.json\$" \
  "^$(re "$DATA")/admin-token\$" \
  "$(re "$DATA")/app'?: No such file"

step "The local route"
hn lan on >/dev/null 2>&1 || true
for port in 47321 47322; do
  if [[ -n $IP ]] && no_answer "http://$IP:$port/v1/health"; then
    tl_pass "port $port doesn't answer plain HTTP on $IP"
  else
    tl_fail "port $port answers on ${IP:-the container IP}, or curl couldn't run" \
      "$(tl_user curl -sS --max-time 3 "http://$IP:$port/v1/health" 2>&1 || true)"
  fi
done
lan=''
for ((i = 1; i <= 10; i++)); do
  lan=$(tl_user curl -sk --max-time 3 "https://$IP:47323/v1/health" 2>&1) || true
  if grep -q '"ok":true' <<<"$lan"; then break; fi
  if ((i < 10)); then sleep 1; fi
done
tl_has "the local route answers over HTTPS on $IP:47323" "$lan" '"ok":true'

step "hypernova status"
st=$(hn status 2>&1) && rc=0 || rc=$?
if [[ $rc == 0 ]]; then tl_pass "status exited 0"; else tl_fail "status exited $rc" "$st"; fi
tl_has "status: daemon, phone API, local route, integration, devices" "$st" \
  'Daemon +running' \
  'Phone API +127\.0\.0\.1:47321' \
  "Local route +port 47323 on $IP_RE" \
  'Integration +hooks, status line, claude function' \
  'Devices +none yet'

step "hypernova doctor"
doc=$(hn doctor 2>&1) || true
want=(
  '✓ Linux on .*(x64|arm64)'
  '✓ Node\.js v[0-9]+\.'
  '✓ The daemon in /opt/hypernova/app/daemon'
  '✓ Shared terminals: node-pty works'
  '! No systemd user service here'
  "✓ Daemon answering as “$(re "$HOST")”"
  '✓ Phone API and local API on loopback only'
  '✓ Hooks and the status line'
  '✓ `claude` in your shell starts a shared terminal'
  'Local network route on port 47323'
)
if [[ $CLAUDE == yes ]]; then
  want+=(
    '✓ Claude Code [0-9]+\.[0-9]+\.[0-9]+ \(~/\.local/bin/claude\)'
    '✗ Claude Code isn’t signed in\.'
    'Run claude once on this server'
  )
fi
tl_has "doctor: what a container has and hasn't" "$doc" "${want[@]}"

step "Pairing a stand-in phone"
t0=$SECONDS
pair=$(tl_user timeout 70 "$HN" pair --no-wait 2>&1) && rc=0 || rc=$?
took=$((SECONDS - t0))
if ((took <= 60)) && [[ $rc != 124 ]]; then
  tl_pass "pair --no-wait returned in ${took} s"
else
  tl_fail "pair --no-wait took ${took} s (status $rc)" "$pair"
fi
link=$(grep -Eo 'https://[^[:space:]]*/pair\?c=[^[:space:]]+' <<<"$pair" | head -n 1) || link=''
tl_has "pair shows a QR code, a one-time link and its expiry" "$pair$(printf '\nlink: %s' "$link")" \
  '█' \
  "^link: https://$IP_RE:47323/pair\?c=[^&]+&" \
  "^link: .*[?&]lan=$IP_RE(&|\$)" \
  "^link: .*[?&]fp=[0-9a-fA-F]{64}(&|\$)" \
  'It works once, for [0-9]+ minutes \(until [0-9:]+\)'
code=${link#*\?c=}
code=${code%%&*}
paired=$(tl_user curl -sS --max-time 15 -X POST -H 'content-type: application/json' \
  -d "{\"code\":\"$code\",\"deviceName\":\"$DEVICE\",\"model\":\"Docker\",\"appVersion\":\"0\"}" \
  http://127.0.0.1:47321/v1/pair 2>&1) || true
token=$(tl_json token <<<"$paired" 2>/dev/null) || token=''
if [[ -n $token && $token != null && -n $code ]]; then
  tl_pass "the stand-in phone paired with code $code"
else
  tl_fail "pairing with code \"$code\" gave no token" "$paired"
fi
snap=$(tl_user curl -sS --max-time 15 -H "authorization: Bearer $token" \
  http://127.0.0.1:47321/v1/snapshot 2>&1) || true
platform=$(tl_json mac.platform <<<"$snap" 2>/dev/null) || platform='(none)'
battery=$(tl_json mac.battery <<<"$snap" 2>/dev/null) || battery='(none)'
unavailable=$(tl_json_keys mac.unavailable <<<"$snap" 2>/dev/null) || unavailable='(none)'
if [[ $platform == linux && $battery == null && $unavailable == 'battery openWindow' ]]; then
  tl_pass "snapshot: linux, no battery, battery and openWindow unavailable"
else
  tl_fail "snapshot: platform $platform, battery $battery, unavailable: $unavailable" "$snap"
fi
lan_snap=$(tl_user curl -sk --max-time 10 -w '\nHTTP %{http_code}\n' -H "authorization: Bearer $token" \
  "https://$IP:47323/v1/snapshot" 2>&1) || true
tl_has "the local route refuses a token without the device's certificate" "$lan_snap" \
  'device_cert_required' '^HTTP 401$'
tl_has "status lists the phone" "$(hn status 2>&1 || true)" "Devices +1 paired \($(re "$DEVICE")\)"

step "A shared terminal started by the claude shell function"
tl_user sh -c 'mkdir -p /tmp/fake && printf "%s\n" "$1" >/tmp/fake/claude && chmod 755 /tmp/fake/claude' sh \
  '#!/bin/sh
echo "boxed-claude says: $*"
exec sleep 120' >/dev/null 2>&1 || true
# An interactive bash in a pseudo-terminal whose input stays open; PATH is
# set again after ~/.bashrc so the stand-in comes first.
docker exec -d -u hypernova -w "$H" -e "HOME=$H" -e "INNER=PATH=/tmp/fake:\$PATH; claude $WORD" "$TL_BOX" \
  sh -c 'sleep 150 | PATH="/tmp/fake:$PATH" script -qfec "bash -i -c \"\$INNER\"" /dev/null >/tmp/claude-shell.log 2>&1' \
  >/dev/null 2>&1 || true
holders=''
for ((i = 1; i <= 10; i++)); do
  holders=$(tl_user "$DATA/bin/hn" ls 2>&1) || true
  if grep -Eq '^[0-9a-f]{10}  hypernova +[0-9]+s  window open' <<<"$holders"; then break; fi
  if ((i < 10)); then sleep 1; fi
done
tl_has "hn ls shows the terminal, open in a window" "$holders" '^[0-9a-f]{10}  hypernova +[0-9]+s  window open'
node=$(tl_user cat /opt/hypernova/node-path 2>/dev/null) || node=''
node=${node//[$'\r\n']/}
screen=$(tl_holder_screen "$TL_BOX" hypernova /opt/hypernova/app/daemon "${node:-/opt/hypernova/node-path}")
tl_has "the holder's terminal shows the stand-in with the word" \
  "$screen"$'\n'"$(tr -d '\n' <<<"$screen")" "boxed-claude says: $WORD"

step "The log"
tl_has "the daemon logs its three listeners" "$(hn logs -n 50 2>&1 || true)" \
  'api on 127\.0\.0\.1:47321' 'local api on 127\.0\.0\.1:47322' 'lan api on'

step "No shared identity: $BOX_B"
start "$BOX_B" "$HOST_B" "$VOL_B" "$IMAGE" --restart unless-stopped || true
wait_up "$BOX_B" 60 || true
same=''
empty=''
for f in daemon.json admin-token hook-secret; do
  a=$(read_file "$BOX_A" "$DATA/$f")
  b=$(read_file "$BOX_B" "$DATA/$f")
  [[ -n $a ]] || empty+=" $BOX_A:$f"
  [[ -n $b ]] || empty+=" $BOX_B:$f"
  [[ -z $a || $a != "$b" ]] || same+=" $f"
done
if [[ -z $same && -z $empty ]]; then
  tl_pass "daemon.json, admin-token and hook-secret all differ between the two"
else
  tl_fail "identity: empty:${empty:- none}; the same in both:${same:- none}"
fi
DAEMON_JSON_A=$(read_file "$BOX_A" "$DATA/daemon.json")
secret=$(read_file "$BOX_A" "$DATA/hook-secret")
secret=${secret//[$'\r\n']/}
settings=$(read_file "$BOX_A" "$H/.claude/settings.json")
if [[ -n $secret && $settings == *"$secret"* ]]; then
  tl_pass "Claude Code's settings carry this container's hook secret"
else
  tl_fail "~/.claude/settings.json doesn't have the hook secret" "$settings"
fi
docker rm -f "$BOX_B" >/dev/null 2>&1 || true

step "A rebuilt image with the same volume: $BOX_UP"
user=$(docker image inspect -f '{{.Config.User}}' "$IMAGE" 2>/dev/null) || user=''
user=${user//[$'\r\n']/}
# Only the version changes; the image's user is put back as it was.
bump='RUN python3 -c '\''import json, sys; p = sys.argv[1]; d = json.load(open(p)); d["version"] = "9.9.9"; open(p, "w").write(json.dumps(d, indent=2) + "\n")'\'' /opt/hypernova/app/daemon/package.json'
dockerfile="FROM $IMAGE"
if [[ -n $user ]]; then
  dockerfile+=$'\nUSER root\n'"$bump"$'\n'"USER $user"
else
  dockerfile+=$'\n'"$bump"
fi
if docker build -q -t "$IMAGE_UP" - <<<"$dockerfile" >/dev/null 2>&1; then
  tl_pass "image $IMAGE_UP built (version 9.9.9)"
else
  tl_fail "image $IMAGE_UP couldn't be built" "$dockerfile"
fi
docker stop -t 3 "$BOX_A" >/dev/null 2>&1 || true
docker rm -f "$BOX_A" >/dev/null 2>&1 || true
TL_BOX=$BOX_UP
start "$BOX_UP" "$HOST" "$VOL_A" "$IMAGE_UP" || true
if wait_up "$BOX_UP" 60; then
  tl_pass "$BOX_UP answers"
else
  tl_fail "$BOX_UP doesn't answer within 60 s" "$(docker logs "$BOX_UP" 2>&1 | tail -n 20 || true)"
fi
tl_has "the new version, the phone still paired" "$(hn version 2>&1 || true)"$'\n'"$(hn status 2>&1 || true)" \
  'hypernova 9\.9\.9' 'Hypernova 9\.9\.9' "Devices +1 paired \($(re "$DEVICE")\)"
daemon_json_up=$(read_file "$BOX_UP" "$DATA/daemon.json")
if [[ -n $DAEMON_JSON_A && $daemon_json_up == "$DAEMON_JSON_A" ]]; then
  tl_pass "the identity (daemon.json) carried over in the volume"
else
  tl_fail "daemon.json changed with the new image" "before: $DAEMON_JSON_A"$'\n'"after:  $daemon_json_up"
fi

step "The restart policy"
docker update --restart unless-stopped "$BOX_UP" >/dev/null 2>&1 || true
pid=$(docker exec "$BOX_UP" pgrep -f 'cli/hypernova.ts run' 2>/dev/null) || pid=''
pid=$(head -n 1 <<<"$pid")
pid=${pid//[$'\r\n ']/}
if [[ $pid =~ ^[0-9]+$ ]]; then
  docker exec -u root "$BOX_UP" kill -9 "$pid" >/dev/null 2>&1 || true
  if wait_up "$BOX_UP" 60; then
    tl_pass "Docker restarted the daemon after kill -9 $pid"
  else
    tl_fail "port 47321 didn't come back within 60 s of kill -9 $pid"
  fi
else
  tl_fail "no daemon process (cli/hypernova.ts run) found" "$pid"
fi

step "Uninstall"
un=$(hn uninstall --yes 2>&1) && rc=0 || rc=$?
if [[ $rc == 0 ]]; then tl_pass "uninstall --yes exited 0"; else tl_fail "uninstall --yes exited $rc" "$un"; fi
tl_has "uninstall says what it removed and what stays" "$un" \
  'Hooks, status line and the claude function removed' \
  'Kept: paired phones and settings' \
  'Claude Code and its sign-in stay'
left=$(tl_user sh -c '
  n=$(grep -c "hypernova shared terminals" "$HOME/.bashrc" 2>/dev/null); echo "bashrc marker lines: ${n:-0}"
  n=$(grep -c "/hooks/" "$HOME/.claude/settings.json" 2>/dev/null); echo "settings hook lines: ${n:-0}"
  ls -d /opt/hypernova/app /opt/hypernova/bin/hypernova 2>&1
  ls "$HOME/.local/share/hypernova" 2>&1' 2>&1) || true
tl_has "the integration and the program are gone, the state stays" "$left" \
  '^bashrc marker lines: 0$' \
  '^settings hook lines: 0$' \
  "/opt/hypernova/app'?: No such file" \
  "/opt/hypernova/bin/hypernova'?: No such file" \
  '^(devices\.json|identity|admin-token)$'

tl_end
