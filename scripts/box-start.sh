#!/bin/bash
# The box's start as the `hypernova` user (box-entrypoint.sh hands over; docs/LINUX.md, "The box"):
#   1. the host's configuration, staged by root, into the box's own ~/.claude and ~/.claude.json;
#   2. Claude Code updated to the newest (offline, the installed one runs, and the log says so);
#   3. autonomy, from HYPERNOVA_BOX_AUTONOMOUS (off unless it's 1);
#   4. the hooks and the claude function, with this box's own secret (hypernova integrate);
#   5. beside the daemon, box-pairing.sh: /work as the projects folder, the local route on, and the
#      pairing code in the log until a phone pairs;
#   6. the daemon in the foreground (the container's command, `hypernova run`).
# CLAUDE_CODE_OAUTH_TOKEN is Claude Code's to read: only whether it's set is said here.
set -u
BOX=/usr/local/lib/hypernova-box
say() { echo "box: $*"; }
cd /work 2>/dev/null || cd "$HOME"

if [ -n "${HYPERNOVA_BOX_STAGE:-}" ] && [ -d "$HYPERNOVA_BOX_STAGE" ]; then
  python3 -I "$BOX/config.py" apply "$HYPERNOVA_BOX_STAGE" "$HOME" || say "the host's configuration couldn't be put in place; the box's own stays"
fi

if [ -n "${CLAUDE_CODE_OAUTH_TOKEN:-}" ]; then
  say "Claude Code signs in with CLAUDE_CODE_OAUTH_TOKEN"
else
  say "CLAUDE_CODE_OAUTH_TOKEN isn't set: Claude Code has no login here. Make one with claude setup-token on any computer and pass it in an --env-file."
fi

# The newest Claude Code at each start. `claude update` says itself whether there was one.
REAL="$HOME/.local/bin/claude"
before="$("$REAL" --version 2>/dev/null | awk '{print $1}')"
out="$(timeout 300 "$REAL" update 2>&1)"
rc=$?
after="$("$REAL" --version 2>/dev/null | awk '{print $1}')"
if [ "$rc" -ne 0 ]; then
  say "Claude Code couldn't update (exit $rc, offline?): running the installed ${after:-?}"
  printf '%s\n' "$out" | tail -n 3 | sed 's/^/box:   /'
elif [ -n "$before" ] && [ "$before" != "$after" ]; then
  say "Claude Code updated: $before → $after"
else
  say "Claude Code ${after:-?}: the newest"
fi

if [ "${HYPERNOVA_BOX_AUTONOMOUS:-0}" = 1 ]; then
  python3 -I "$BOX/config.py" autonomy on "$HOME"
else
  python3 -I "$BOX/config.py" autonomy off "$HOME"
fi

if ! hypernova integrate >/dev/null 2>&1; then
  say "couldn't set up the hooks and the claude function; run hypernova doctor"
fi

"$BOX/pairing.sh" &
exec "$@"
