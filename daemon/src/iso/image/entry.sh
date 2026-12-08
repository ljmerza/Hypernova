#!/bin/sh
# An isolated session's container starts here, as root, only to: set the firewall, make the home the session
# user's, write its ~/.claude.json, then run the hook forwarder as that user with no capabilities and
# no_new_privs. Claude Code itself comes later, by `docker exec -u`. The server waits for /tmp/.iso-ready.
#
# Env (from the server): ISO_HOME, ISO_CWD, ISO_UID, ISO_GID, ISO_NETWORK (internet|lan), ISO_HOST_ADDRS,
# ISO_HOST_PORTS, ISO_HOME_PUBLIC.
set -eu
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export PATH
umask 022
READY=/tmp/.iso-ready
fail() {
  echo "fail: $*" > "$READY"
  echo "iso: $*" >&2
  exit 1
}
[ -n "${ISO_HOME:-}" ] && [ -n "${ISO_CWD:-}" ] && [ -n "${ISO_UID:-}" ] && [ -n "${ISO_GID:-}" ] || fail "missing settings"
[ "$ISO_UID" != 0 ] || fail "the session's user can't be root"

/iso-image/firewall.sh "${ISO_NETWORK:-internet}" > /tmp/.iso-firewall 2>&1 || fail "firewall: $(tail -n 1 /tmp/.iso-firewall)"

# Docker made the home (a tmpfs) and the mount points under it as root.
chmod 0755 "$ISO_HOME"
chown "$ISO_UID:$ISO_GID" "$ISO_HOME"
python3 -I /iso-image/setup.py || fail "setup"

echo ok > "$READY"
cd /
exec setpriv --reuid="$ISO_UID" --regid="$ISO_GID" --init-groups --inh-caps=-all --bounding-set=-all --no-new-privs \
  env -i HOME="$ISO_HOME" USER=iso LOGNAME=iso LANG=C.UTF-8 PATH=/usr/local/bin:/usr/bin:/bin \
  python3 -I /iso-image/fwd.py
