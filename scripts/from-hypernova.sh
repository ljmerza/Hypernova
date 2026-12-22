# shellcheck shell=bash
# Takes over from Hypernova, the name this app had until 2.0. The installers source it and call from_hypernova before
# they make Nebrio's own folder; with no Hypernova of this account's here it does nothing.
#
# Hypernova's own `uninstall` takes its hooks, status line, shell functions, service and command away and keeps its data;
# then the data folder is moved, whole. A link stays in its place, for the shared terminals still open: they go on
# running, know their folder by the old name, and Nebrio finds them. Nothing is deleted, and docs/INSTALL.md, "From
# Hypernova", says how to go back.

# from_hypernova <its data> <ours> <its logs> <our logs> <its command>
from_hypernova() {
  local old=$1 new=$2 old_logs=$3 new_logs=$4 command=$5 tag running
  # A link is what an earlier move left.
  if [ ! -d "$old" ] || [ -L "$old" ]; then return 0; fi
  if [ ! -f "$old/devices.json" ] && [ ! -f "$old/settings.json" ]; then return 0; fi
  if [ -e "$new" ] || [ -L "$new" ]; then
    printf '%s\n' "Hypernova's data is still in $old, and Nebrio has its own in $new: left as they are."
    return 0
  fi

  # An isolated session is tied to the server that started it: Nebrio couldn't watch or end one of Hypernova's.
  if command -v docker >/dev/null 2>&1; then
    if command -v sha256sum >/dev/null 2>&1; then tag=$(printf %s "$old" | sha256sum); else tag=$(printf %s "$old" | shasum -a 256); fi
    running=$(docker ps -q --filter label=iso=1 --filter "label=iso.server=${tag:0:10}" --filter label=iso.kind=session 2>/dev/null | wc -l) || running=0
    if [ "$((running))" -gt 0 ]; then
      printf '%s\n' "Isolated sessions of Hypernova's are still running ($((running))). Stop them first (hypernova isolated list, then hypernova isolated stop <id>), and run this again. Nothing was changed." >&2
      return 1
    fi
  fi

  printf '%s\n' "Hypernova is called Nebrio now. Moving this server over: paired phones, settings and history come along, and open shared terminals keep running."
  if [ -x "$command" ]; then
    "$command" uninstall --yes || {
      printf '%s\n' "Hypernova couldn't be stopped and removed (above). Its data is still in $old, unchanged." >&2
      return 1
    }
  elif command -v systemctl >/dev/null 2>&1 && systemctl --user is-active --quiet hypernova 2>/dev/null; then
    printf '%s\n' "Hypernova's service is running, but its command isn't at $command to stop it with. Run: systemctl --user disable --now hypernova  and then this again. Nothing was changed." >&2
    return 1
  fi

  mkdir -p -- "$(dirname -- "$new")" "$(dirname -- "$new_logs")" || return 1
  mv -- "$old" "$new" || return 1
  ln -s -- "$new" "$old" || return 1
  if [ -d "$old_logs" ] && [ ! -L "$old_logs" ] && [ ! -e "$new_logs" ]; then
    mv -- "$old_logs" "$new_logs" && ln -s -- "$new_logs" "$old_logs" || return 1
  fi
  printf '%s\n' "Its data is in $new now."
}
