#!/bin/bash
# The box's `claude` (Dockerfile.box puts it first on the PATH and in CLAUDE_BIN, so the daemon, the
# shell and `docker exec` all come here). It runs the real Claude Code in ~/.local/bin. With
# HYPERNOVA_BOX_AUTONOMOUS=1, a permission mode given on the command line (a phone's session names
# one) becomes bypassPermissions; settings.json's defaultMode covers runs that name none
# (box-config.py). Off, it changes nothing. Only in the box: never on a host (docs/DECISIONS.md, "The box").
REAL="$HOME/.local/bin/claude"
if [ "${HYPERNOVA_BOX_AUTONOMOUS:-0}" != 1 ]; then exec "$REAL" "$@"; fi
args=()
mode_next=0
rest=0
for a in "$@"; do
  if [ "$rest" = 1 ]; then args+=("$a"); continue; fi
  if [ "$mode_next" = 1 ]; then args+=(bypassPermissions); mode_next=0; continue; fi
  case "$a" in
    --) rest=1; args+=("$a") ;;
    --permission-mode) mode_next=1; args+=("$a") ;;
    --permission-mode=*) args+=(--permission-mode=bypassPermissions) ;;
    *) args+=("$a") ;;
  esac
done
exec "$REAL" "${args[@]}"
