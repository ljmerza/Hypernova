#!/bin/sh
# The box's first step (Dockerfile.box; docs/LINUX.md, "The box"), as root, the only part that is:
#   1. the firewall (box-firewall.sh): internet (the default: public addresses only) or allowlist,
#      from HYPERNOVA_BOX_NETWORK, unless it's open; without it the box doesn't start, rather than
#      start open;
#   2. the host's Claude Code configuration, read from /host-claude (root's alone) into a fresh
#      folder for the user: only the allowed items, and of ~/.claude.json only its mcpServers;
#   3. then everything else as the `hypernova` user, with no capabilities and no way to gain any
#      (box-start.sh), so nothing in the box can change the firewall or read /host-claude.
# Nothing here prints CLAUDE_CODE_OAUTH_TOKEN, or reads anything from the user's own folders.
set -eu
# Root's own PATH: the image's puts the user's folders first, which root must never run from.
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export PATH
BOX=/usr/local/lib/hypernova-box
say() { echo "box: $*"; }

if [ "$(id -u)" -ne 0 ]; then
  say "the box starts as root, to set up its firewall, and then runs as hypernova. Don't run it with --user." >&2
  exit 1
fi

NETWORK="${HYPERNOVA_BOX_NETWORK:-internet}"
case "$NETWORK" in
  open) say "network: open (HYPERNOVA_BOX_NETWORK=open): no firewall, the box reaches anything the host's network does" ;;
  internet|allowlist)
    if ! "$BOX/firewall.sh" "$NETWORK"; then
      say "the firewall ($NETWORK) couldn't be set up, so the box won't start. Run it with --cap-add NET_ADMIN, or HYPERNOVA_BOX_NETWORK=open to go without." >&2
      exit 1
    fi
    ;;
  *) say "HYPERNOVA_BOX_NETWORK is internet (the default), allowlist or open, not $NETWORK, so the box won't start" >&2; exit 2 ;;
esac

# The host's folder goes under /host-claude (at /host-claude/claude), never over it: /host-claude
# itself must stay root's alone, or the box's user could read all of it.
if [ "$(stat -c '%u %a' /host-claude 2>/dev/null)" != "0 700" ]; then
  say "/host-claude must stay root's (mount the host's ~/.claude at /host-claude/claude, ~/.claude.json at /host-claude/claude.json), so the box won't start." >&2
  exit 1
fi
stage="$(mktemp -d /tmp/box-config.XXXXXX)"
python3 -I "$BOX/config.py" stage /host-claude "$stage"
chown -R hypernova:hypernova "$stage"

exec setpriv --reuid=hypernova --regid=hypernova --init-groups --inh-caps=-all --bounding-set=-all --no-new-privs \
  env HOME=/home/hypernova USER=hypernova LOGNAME=hypernova SHELL=/bin/bash \
  PATH=/usr/local/lib/hypernova-box/bin:/opt/hypernova/bin:/home/hypernova/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
  HYPERNOVA_BOX_STAGE="$stage" "$BOX/start.sh" "$@"
