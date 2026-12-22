#!/usr/bin/env bash
# End-to-end test of the move from Hypernova (this app's name until 2.0) on a fresh Ubuntu 24.04 server with systemd, in
# a Docker container: the last Hypernova is installed from its release, a phone is paired and a shared terminal opened;
# then this checkout's installer runs, and Nebrio has to have all of it, with nothing of Hypernova left running.
#
#   scripts/test-from-hypernova.sh [--keep]
#
# Downloads the old release from GitHub ($NEBRIO_OLD_TAG, default the last one). Needs Docker (privileged containers).
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
OLD_TAG=${NEBRIO_OLD_TAG:-v1.13.2}

# shellcheck source=test-lib.sh
source "$HERE/test-lib.sh"
TL_KEEP=0
[ "${1:-}" != --keep ] || TL_KEEP=1

IMAGE=${NEBRIO_SYSTEMD_IMAGE:-nebrio-systemd-test}
BOX=nebrio-from-hypernova-$$
VPS_USER=kit
H=/home/$VPS_USER
OLD=$H/.local/share/hypernova
NEW=$H/.local/share/nebrio
WORD=marmalade
WORK=$(mktemp -d)
trap 'tl_vps_done; rm -rf -- "$WORK"' EXIT
trap 'exit 130' INT TERM

step() { printf '\n▸ %s\n' "$*"; }
api() { # <method> <path> <token> [body]: the status, then the body
  local args=(-sS --max-time 15 -X "$1" -H 'protocol: 2' -H 'content-type: application/json' -w '\n%{http_code}')
  [ -z "$3" ] || args+=(-H "authorization: Bearer $3")
  [ -z "${4:-}" ] || args+=(-d "$4")
  tl_root curl "${args[@]}" "http://127.0.0.1:47321$2" 2>&1
}
is() { # <words> <got> <want>
  if [ "$2" = "$3" ]; then tl_pass "$1"; else tl_fail "$1: \"$3\" expected" "$2"; fi
}
install() { # <archive> <flags...>
  INSTALL_OUT=$(tl_user bash -c 'cd "$HOME" && tar -xzf "$1" && exec bash "$(tar -tzf "$1" | sed -n "s|/.*||;1p")/scripts/install-linux.sh" --yes' bash "$1" 2>&1) && INSTALL_RC=0 || INSTALL_RC=$?
}
put() { docker cp "$1" "$BOX:$H/" >/dev/null && tl_root chown "$VPS_USER:$VPS_USER" "$H/$(basename "$1")"; }

step "A server with Hypernova $OLD_TAG on it"
tl_vps_image "$IMAGE" ubuntu:24.04 "$VPS_USER" ca-certificates curl >/dev/null
tl_vps_start "$IMAGE" "$BOX" nova-vps "$VPS_USER" >/dev/null 2>&1 || true
if tl_vps_booted; then tl_pass "systemd is up"; else tl_fail "systemd didn't come up"; fi
curl -fsSL -o "$WORK/hypernova-server-$OLD_TAG-linux.tar.gz" "https://github.com/ljmerza/Hypernova/releases/download/$OLD_TAG/hypernova-server-$OLD_TAG-linux.tar.gz"
tl_fake_claude 2.7.31 900
tl_user mkdir -p "$H/proj" "$OLD"
tl_user sh -c 'printf %s "$2" >"$1/settings.json"' sh "$OLD" '{"releaseCheck":false,"autoUpdate":false,"claudeAgents":false,"isolatedLimit":3}'
put "$WORK/hypernova-server-$OLD_TAG-linux.tar.gz"
install "hypernova-server-$OLD_TAG-linux.tar.gz"
is "Hypernova installs" "$INSTALL_RC" 0
[ "$INSTALL_RC" = 0 ] || printf '%s\n' "$INSTALL_OUT" | tail -20
tl_wait_health 60 || tl_fail "Hypernova doesn't answer"

step "In use: a paired phone, and a session in a shared terminal"
link=$(tl_user sh -c 'timeout 6 "$HOME/.local/bin/hypernova" pair 2>&1' || true)
code=$(grep -oE '[?&]c=[^&[:space:]]+' <<<"$link" | head -1 | cut -d= -f2)
phone=$(api POST /api/link-phone '' "{\"passcode\":\"$code\",\"phoneName\":\"Pixel\",\"llm\":\"Pixel 9\",\"appRelease\":\"1.13.2\",\"appCopyRef\":\"install-0123456789abcdef\"}")
token=$(head -n -1 <<<"$phone" | tl_json secret 2>/dev/null) || token=''
if [ -n "$token" ] && [ "$token" != null ]; then tl_pass "a phone is paired"; else tl_fail "no phone could be paired" "$link"$'\n'"$phone"; fi
started=$(api POST /api/chats "$token" "{\"workspacePath\":\"$H/proj\",\"prompt\":\"$WORD\",\"askMode\":\"default\"}")
sid=$(head -n -1 <<<"$started" | tl_json chat.ref 2>/dev/null) || sid=''
if [ -n "$sid" ] && [ "$sid" != null ]; then tl_pass "a session started"; else tl_fail "no session" "$started"; fi
sleep 3
meta=$(tl_user sh -c 'cat "$1"/terms/*.json | head -c 4000' sh "$OLD") || meta=''
holder=$(tl_json pid <<<"$meta" 2>/dev/null) || holder=''
term=$(tl_json id <<<"$meta" 2>/dev/null) || term=''
if tl_alive "$holder"; then tl_pass "its terminal runs (pid $holder)"; else tl_fail "no terminal" "$meta"; fi
# The stand-in Claude Code has no prompt box, so a message is refused: the same way before and after.
# daemon/test/holder-upgrade.test.ts types into an old terminal that has one.
before=$(api POST "/api/chats/$sid/say" "$token" '{"content":"before the move"}')
hooks=$(tl_user cat "$H/.claude/settings.json" 2>/dev/null) || hooks=''
tl_has "Hypernova's hooks are in Claude Code's settings" "$hooks" 'hypernova'

step "Nebrio's installer"
packed=$(bash "$REPO/scripts/pack-linux.sh" | tail -n 1)
put "$packed"
install "$(basename "$packed")"
is "Nebrio installs" "$INSTALL_RC" 0
tl_has "it says what it does" "$INSTALL_OUT" 'Hypernova is called Nebrio now' 'Its data is in .*/nebrio now' '✓ The service: nebrio\.service, running'
[ "$INSTALL_RC" = 0 ] || printf '%s\n' "$INSTALL_OUT" | tail -30
tl_wait_health 60 || tl_fail "Nebrio doesn't answer" "$(tl_user "$H/.local/bin/nebrio" logs -n 30 2>&1 || true)"

step "Everything came along"
is "the phone's still paired" "$(api GET /api/overview "$token" | tail -1)" 200
tl_has "the settings are the same" "$(tl_user cat "$NEW/settings.json")" '"isolatedLimit": *3'
if tl_alive "$holder"; then tl_pass "the terminal opened by Hypernova still runs (pid $holder)"; else tl_fail "the terminal is gone"; fi
found=''
for _ in 1 2 3 4 5 6 7 8 9 10; do
  found=$(api GET /api/overview "$token" | head -n -1)
  if grep -q "\"$term\"" <<<"$found"; then break; fi
  sleep 1
done
tl_has "Nebrio lists its session with that terminal" "$found" "$sid" "$term"
said=$(api POST "/api/chats/$sid/say" "$token" '{"content":"after the move"}')
is "a message to it is answered as Hypernova did" "$said" "${before//Hypernova/Nebrio}"
node=$(tl_user cat "$NEW/node-path" 2>/dev/null) || node=''
seen=$(tl_holder_screen "$BOX" "$VPS_USER" "$NEW/app/daemon" "${node:-$NEW/node-path}")
tl_has "its screen is as it was" "$seen$(tr -d '\n' <<<"$seen")" "$WORD"

step "Nothing of Hypernova is left running or hooked in"
hooks=$(tl_user cat "$H/.claude/settings.json")
tl_lacks "no Hypernova hook" "$hooks" '[Hh]ypernova'
tl_has "Nebrio's hooks" "$hooks" 'nebrio'
is "its service is gone" "$(tl_user_systemctl is-active hypernova.service 2>/dev/null || true)" inactive
tl_lacks "its command and shell functions are gone" "$(tl_user sh -c 'ls "$HOME/.local/bin"; cat "$HOME/.bashrc"')" '[Hh]ypernova'
is "a link stands where its data was" "$(tl_user readlink "$OLD")" "$NEW"

step "Once is enough, and a restart changes nothing"
install "$(basename "$packed")"
is "the installer again" "$INSTALL_RC" 0
tl_lacks "it doesn't move anything twice" "$INSTALL_OUT" 'Hypernova'
docker restart "$BOX" >/dev/null 2>&1 || true
tl_vps_booted || true
if tl_wait_health 90; then tl_pass "Nebrio answers after a reboot"; else tl_fail "Nebrio doesn't answer after a reboot"; fi
is "the phone's still paired after it" "$(api GET /api/overview "$token" | tail -1)" 200

tl_end
