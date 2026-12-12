#!/usr/bin/env bash
# The server's .deb, end to end, in Docker: a machine with systemd as its first process and a normal
# user with sudo, with neither curl nor a compiler, so the package's Depends have to bring them. For
# each image it installs the package with apt, then checks that:
#   - installing touches no service and no home folder, and says what's next;
#   - root is refused, and a user's hypernova-server-setup does the normal per-user install from it,
#     asking sudo for no package;
#   - upgrading the package leaves the running server and a session's holder as they are, and setup
#     then moves that user's copy on, with the holder still running;
#   - setup won't go back from a server that's newer than the package, unless --force;
#   - removing and purging take the system's files and leave the running server, its state and its
#     session alone; `hypernova uninstall` still works afterwards.
# The claude on PATH is a fake that echoes what it was given and sleeps, so no account is used. The container is
# privileged, because systemd manages its own cgroups (in a cgroup namespace of its own, so it never
# sees this machine's), and publishes nothing to the network.
#
#   scripts/test-server-deb.sh [--deb <new.deb>] [--keep] [image ...]      default: ubuntu:24.04 debian:12 debian:13
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KEEP=0
NEW=""
IMAGES=()
while [ $# -gt 0 ]; do
  case "$1" in
    --keep) KEEP=1; shift ;;
    --deb) NEW="${2:?--deb needs a file}"; shift 2 ;;
    -*) echo "test-server-deb.sh: unknown option $1" >&2; exit 2 ;;
    *) IMAGES+=("$1"); shift ;;
  esac
done
[ ${#IMAGES[@]} -gt 0 ] || IMAGES=(ubuntu:24.04 debian:12 debian:13)

# The checks' counting and words, and the machine in a container (scripts/test-lib.sh).
. "$ROOT/scripts/test-lib.sh"
TL_KEEP=$KEEP

ARCH="$(dpkg --print-architecture)"
[ -n "$NEW" ] || NEW="$("$ROOT/scripts/pack-deb.sh" "$ARCH" | tail -n 1)"
OLD="$("$ROOT/scripts/pack-deb.sh" "$ARCH" --version 0.0.1 | tail -n 1)"
NEW_VERSION="$(dpkg-deb -f "$NEW" Version)"

# ── The file itself ────────────────────────────────────────────────────────
echo "The package ($(basename "$NEW"))"
tl_has "its control fields" "$(dpkg-deb -f "$NEW")" '^Package: hypernova-server$' "^Architecture: $ARCH\$" '^Depends: .*build-essential' '^Depends: .*curl' '^Depends: .*lsof'
listing="$(dpkg-deb -c "$NEW")"
tl_has "its files: the release in /usr/lib, the setup command, all root's" "$listing" \
  'root/root .* \./usr/lib/hypernova-server/daemon/src/main\.ts$' 'root/root .* \./usr/lib/hypernova-server/scripts/install-linux\.sh$' \
  '^-rwxr-xr-x root/root .* \./usr/bin/hypernova-server-setup$' '\./usr/lib/hypernova-server/THIRD-PARTY-NOTICES\.md$' '\./usr/lib/hypernova-server/LICENSE-Apache-2\.0\.txt$' '\./usr/share/doc/hypernova-server/copyright$'
tl_lacks "nothing outside those folders, no node_modules" "$listing" '\./(etc|home|root|var|lib/systemd|usr/lib/systemd)/|node_modules'
# The owner column only: on CI the packer is "runner", which is also a folder in the daemon (daemon/src/runner/).
tl_lacks "no file owned by the packer" "$listing" "^[^ ]+ $(id -un)/"

one_image() {
  local IMAGE="$1" TAG NAME
  TAG="hypernova-deb-test-$(printf '%s' "$IMAGE" | tr -c 'a-z0-9' '-')"
  NAME="hypernova-deb-$$-$(printf '%s' "$IMAGE" | tr -c 'a-z0-9' '-')"
  echo
  echo "$IMAGE"
  # A machine with systemd as its first process and a user, ada, with sudo; no curl, no compiler.
  tl_vps_image "$TAG" "$IMAGE" ada
  tl_vps_start "$TAG" "$NAME" deb-test ada
  trap 'tl_vps_done' RETURN

  if tl_vps_booted; then tl_pass "systemd runs as the machine's first process ($TL_BOOT_STATE)"; else tl_fail "systemd didn't finish starting ($TL_BOOT_STATE)"; return 0; fi

  apt_do() { docker exec -e DEBIAN_FRONTEND=noninteractive "$NAME" apt-get "$@" 2>&1; }
  version_of() { docker exec "$NAME" sed -n 's/^ *"version": *"\([^"]*\)".*/\1/p' "$1" 2>/dev/null | head -n 1; }
  local HN=/home/ada/.local/bin/hypernova STATE=/home/ada/.local/share/hypernova

  # /var/tmp: Debian 13 mounts a tmpfs on /tmp when it boots, which docker cp doesn't see.
  docker cp "$OLD" "$NAME:/var/tmp/old.deb" >/dev/null
  docker cp "$NEW" "$NAME:/var/tmp/new.deb" >/dev/null

  # ── Installing the package ─────────────────────────────────────────────
  local before after out rc
  docker exec "$NAME" sh -c 'for c in curl g++ make git python3 lsof; do command -v $c; done; true' | grep -q . && tl_fail "the image should have none of what Depends brings" || tl_pass "before the package: no curl, compiler, git, python3 or lsof"
  before="$(docker exec "$NAME" find /home /root -type f | sort)"
  apt_do update -qq >/dev/null
  out="$(apt_do install -y -q --no-install-recommends /var/tmp/old.deb)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "apt installs it, with its Depends" || { tl_fail "apt install exited $rc" "$out"; return 0; }
  tl_has "its postinst says what's next" "$out" "Hypernova's server is unpacked, not set up yet" 'hypernova-server-setup'
  after="$(docker exec "$NAME" find /home /root -type f | sort)"
  [ "$before" = "$after" ] && tl_pass "no file changed in any home folder" || tl_fail "installing changed a home folder" "$(diff <(printf '%s\n' "$before") <(printf '%s\n' "$after") || true)"
  tl_lacks "no service for anyone" "$(docker exec "$NAME" sh -c 'find /etc/systemd /usr/lib/systemd /lib/systemd -name "*hypernova*" 2>/dev/null; dpkg -L hypernova-server | grep -E "systemd|^/etc|^/home" || true')" 'hypernova|systemd|/etc|/home'
  tl_has "and everything Depends promised is there" "$(docker exec "$NAME" sh -c 'for c in curl g++ make git python3 lsof ps openssl; do command -v $c; done')" 'curl' 'g\+\+' 'make' 'git' 'python3' 'lsof' 'ps' 'openssl'

  # ── Setup, as a user ───────────────────────────────────────────────────
  out="$(docker exec "$NAME" hypernova-server-setup --yes 2>&1)" && rc=0 || rc=$?
  [ "$rc" -ne 0 ] && tl_pass "as root it refuses" || tl_fail "root wasn't refused" "$out"
  tl_has "and says who should run it" "$out" 'run it as the user who will run the agents'
  # The stand-in for Claude Code (scripts/test-lib.sh's), where Anthropic's installer puts it, and a project.
  tl_fake_claude 2.1.0 3000
  tl_user mkdir -p proj
  # Not GitHub from a test machine: no looking for releases. The stand-in is no `claude agents`: shared terminals.
  tl_user sh -c "mkdir -p $STATE && printf '{\"releaseCheck\":false,\"autoUpdate\":false,\"claudeAgents\":false}\n' > $STATE/settings.json"
  out="$(tl_user hypernova-server-setup --yes 2>&1)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "hypernova-server-setup exits 0 as ada" || tl_fail "hypernova-server-setup exited $rc" "$out"
  tl_has "it downloads Node.js, builds the terminal module, finds Claude Code and starts the service" "$out" \
    'Downloading Node\.js v24\.' '✓ The daemon installed in ~/\.local/share/hypernova/app/daemon · shared terminals ready \(terminal module built\)' \
    '✓ Claude Code 2\.1\.0 · ~/\.local/bin/claude' '✓ The service: hypernova\.service, running, starts at boot with nobody logged in' 'Pair your phone: hypernova pair'
  tl_lacks "Depends covered it: no package asked of sudo" "$out" 'Installing system packages'
  local unit
  unit="$(tl_user cat .config/systemd/user/hypernova.service 2>&1)"
  tl_has "the service runs the user's own copy" "$unit" "\"$STATE/app/daemon/src/main\\.ts\"" '^KillMode=process$'
  tl_lacks "not the package's" "$unit" '/usr/lib/hypernova-server'
  tl_has "it counts as a package's install, so it can update itself" "$(tl_user cat "$STATE/app/daemon/install.json")" '"source":"package"' '"version":"0\.0\.1"'
  tl_wait_health 30 || true
  tl_has "the phone API and the local API answer" "$(tl_health 47321)$(tl_health 47322)" '"ok":true.*"ok":true'
  tl_has "status says it runs" "$(tl_user "$HN" status 2>&1 || true)" 'Daemon +running \(pid [0-9]+\), hypernova\.service active, starts at boot'

  # A session of the daemon's, in its holder: what an upgrade or a removal must never end.
  local token made holder="" pid1 pid2
  token="$(tl_user cat "$STATE/admin-token")"
  # A new session as a client starts one now (docs/PROTOCOL.md): POST /api/chats, with the Protocol header.
  made="$(docker exec "$NAME" curl -sS --max-time 15 -H "authorization: Bearer $token" -H 'Protocol: 2' -H 'content-type: application/json' -d '{"workspacePath":"/home/ada/proj","prompt":"deb-hello"}' http://127.0.0.1:47321/api/chats 2>&1 || true)"
  for _ in $(seq 1 20); do
    holder="$(tl_user sh -c "cat $STATE/terms/*.json 2>/dev/null" | grep -o '"pid": *[0-9]*' | head -n 1 | grep -o '[0-9]*$' || true)"
    [ -n "$holder" ] && break
    sleep 0.5
  done
  [ -n "$holder" ] && tl_pass "a session runs in a holder (pid $holder)" || tl_fail "no holder" "$made"
  pid1="$(tl_service_pid)"
  local tokensum
  tokensum="$(docker exec "$NAME" sha256sum "$STATE/admin-token")"

  # ── Upgrading the package ──────────────────────────────────────────────
  out="$(apt_do install -y -q --no-install-recommends /var/tmp/new.deb)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "apt upgrades it to $NEW_VERSION" || tl_fail "the upgrade exited $rc" "$out"
  tl_has "its postinst says running servers aren't touched" "$out" 'is upgraded\. Servers already running'
  [ "$(version_of /usr/lib/hypernova-server/daemon/package.json)" = "$NEW_VERSION" ] && tl_pass "the system's copy is the new one" || tl_fail "the system's copy is $(version_of /usr/lib/hypernova-server/daemon/package.json)"
  [ "$(version_of "$STATE/app/daemon/package.json")" = 0.0.1 ] && tl_pass "the user's copy isn't touched" || tl_fail "the user's copy changed"
  [ "$(tl_service_pid)" = "$pid1" ] && [ -n "$(tl_health 47322)" ] && tl_pass "the same daemon keeps running and answering (pid $pid1)" || tl_fail "the daemon changed: $pid1 is now $(tl_service_pid)"
  [ -n "$holder" ] && tl_alive "$holder" && tl_pass "and so does the holder" || tl_fail "the holder ended with the upgrade"

  out="$(tl_user hypernova-server-setup --yes 2>&1)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "setup again exits 0" || tl_fail "setup again exited $rc" "$out"
  [ "$(version_of "$STATE/app/daemon/package.json")" = "$NEW_VERSION" ] && tl_pass "and moves the user's copy to $NEW_VERSION" || tl_fail "the user's copy is $(version_of "$STATE/app/daemon/package.json")"
  tl_wait_health 30 || true
  pid2="$(tl_service_pid)"
  [ "$pid2" != "$pid1" ] && [ -n "$(tl_health 47322)" ] && tl_pass "a new daemon answers (pid $pid2)" || tl_fail "no new daemon: $pid2"
  [ -n "$holder" ] && tl_alive "$holder" && tl_pass "the holder keeps running through that" || tl_fail "the holder ended with setup"
  [ "$(docker exec "$NAME" sha256sum "$STATE/admin-token")" = "$tokensum" ] && tl_pass "the server's secrets are the same" || tl_fail "the admin token changed"

  # ── Never back by accident ─────────────────────────────────────────────
  apt_do install -y -q --allow-downgrades --no-install-recommends /var/tmp/old.deb >/dev/null || tl_fail "apt wouldn't downgrade"
  out="$(tl_user hypernova-server-setup --yes 2>&1)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_has "setup won't go back from a newer server" "$out" "already on $NEW_VERSION, newer than this package \\(0\\.0\\.1\\)" '--force' || tl_fail "the newer server: exit $rc" "$out"
  [ "$(version_of "$STATE/app/daemon/package.json")" = "$NEW_VERSION" ] && [ "$(tl_service_pid)" = "$pid2" ] && tl_pass "and nothing changed" || tl_fail "it went back"
  apt_do install -y -q --no-install-recommends /var/tmp/new.deb >/dev/null || tl_fail "apt wouldn't upgrade again"

  # ── Removing it ────────────────────────────────────────────────────────
  out="$(apt_do remove -y -q hypernova-server)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "apt removes it" || tl_fail "remove exited $rc" "$out"
  tl_has "its postrm says the server stays, and how to take it out" "$out" 'package is gone\. A server you set up from it keeps running' 'hypernova uninstall'
  tl_lacks "the system's files are gone" "$(docker exec "$NAME" sh -c 'ls -d /usr/lib/hypernova-server /usr/bin/hypernova-server-setup 2>/dev/null || true')" 'hypernova'
  [ "$(tl_service_pid)" = "$pid2" ] && [ -n "$(tl_health 47322)" ] && tl_pass "the running server isn't touched" || tl_fail "the daemon went with the package"
  [ -n "$holder" ] && tl_alive "$holder" && tl_pass "nor the session" || tl_fail "the holder ended with the removal"
  tl_has "the hypernova command still works" "$(tl_user "$HN" status 2>&1 || true)" 'Daemon +running'
  [ "$(docker exec "$NAME" sha256sum "$STATE/admin-token")" = "$tokensum" ] && tl_pass "the state stays" || tl_fail "the state changed"

  apt_do install -y -q --no-install-recommends /var/tmp/new.deb >/dev/null || tl_fail "apt wouldn't install it again"
  out="$(apt_do purge -y -q hypernova-server)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "apt purges it" || tl_fail "purge exited $rc" "$out"
  tl_lacks "nothing of it is left to dpkg" "$(docker exec "$NAME" dpkg -l hypernova-server 2>&1 | grep '^[a-z][a-z] ' || true)" '^[a-z]i |^rc '
  [ "$(tl_service_pid)" = "$pid2" ] && [ -n "$(tl_health 47322)" ] && tl_pass "purging leaves the running server alone too" || tl_fail "the daemon went with the purge"
  [ "$(docker exec "$NAME" sha256sum "$STATE/admin-token")" = "$tokensum" ] && tl_pass "and every user's state" || tl_fail "purge took the state"

  # ── And the user's own way out ─────────────────────────────────────────
  out="$(tl_user "$HN" uninstall --yes 2>&1)" && rc=0 || rc=$?
  [ "$rc" -eq 0 ] && tl_pass "hypernova uninstall still works with the package gone" || tl_fail "uninstall exited $rc" "$out"
  tl_has "paired phones and settings stay" "$(tl_user ls "$STATE" 2>&1)" 'admin-token'
  [ -z "$(tl_health 47322)" ] && tl_pass "nothing answers any more" || tl_fail "the daemon still answers"
}

for image in "${IMAGES[@]}"; do one_image "$image"; done

tl_end
