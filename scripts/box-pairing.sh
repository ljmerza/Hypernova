#!/bin/bash
# Beside the box's daemon (box-start.sh): once it answers, /work becomes its projects folder and the
# local route goes on; then, while no phone is paired, the pairing QR code and address go to the
# container's log (`docker logs`), a fresh code each time one runs out, for an hour.
set -u
say() { echo "box: $*"; }
SUPPORT="$HOME/.local/share/hypernova"
LOCAL="http://127.0.0.1:${HYPERNOVA_LOCAL_PORT:-47322}"

for _ in $(seq 1 120); do
  curl -fsS --max-time 2 "http://127.0.0.1:${HYPERNOVA_API_PORT:-47321}/v1/health" >/dev/null 2>&1 && break
  sleep 1
done
local_api() { curl -fsS --max-time 10 -H "authorization: Bearer $(cat "$SUPPORT/admin-token" 2>/dev/null)" -H 'content-type: application/json' "$@"; }

local_api -d '{"projectsRoot":"/work"}' "$LOCAL/local/settings" >/dev/null 2>&1 || say "couldn't make /work the projects folder"
hypernova lan on >/dev/null 2>&1 || say "couldn't turn the local route on: hypernova lan on"

if [ -z "${HYPERNOVA_ADVERTISE:-}" ]; then
  say "HYPERNOVA_ADVERTISE isn't set: the pairing code names the container's own address, which no phone reaches. Set it to <host's LAN address>:<published port>."
fi

paired() {
  local_api "$LOCAL/local/devices" 2>/dev/null | python3 -I -c 'import json,sys
print(len(json.load(sys.stdin).get("devices") or []))' 2>/dev/null || echo 0
}
n="$(paired)"
if [ "$n" != 0 ]; then
  say "$n phone(s) paired already. Another: docker exec -u hypernova -it <container> hypernova pair"
  exit 0
fi
for round in 1 2 3 4 5 6; do
  say "pairing (no phone yet), code $round of 6:"
  if hypernova pair; then exit 0; fi
  [ "$(paired)" != 0 ] && exit 0
done
say "no phone paired within the hour. A new code: docker restart <container>, or docker exec -u hypernova -it <container> hypernova pair"
