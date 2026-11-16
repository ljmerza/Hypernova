#!/bin/bash
# The box's firewall (docs/LINUX.md, "The box"; docs/SECURITY-MODEL.md, "The box"), set up by
# box-entrypoint.sh as root at each start, in the container's own network namespace (it needs
# --cap-add NET_ADMIN). Two modes, from HYPERNOVA_BOX_NETWORK:
#
#   internet (the default): out to any public address, any port. Refused: the private and special
#         IPv4 ranges (10/8, 172.16/12, 192.168/16, 169.254/16, 100.64/10, 127/8 off loopback, 0/8,
#         224/4, 240/4), the Docker gateway and every network the container is on, so the box
#         reaches neither the host nor its LAN nor other containers. The standard ranges, nothing of
#         one particular network. DNS only to the container's own resolvers.
#   allowlist: after Anthropic's reference devcontainer (init-firewall.sh in anthropics/claude-code):
#         an ipset of the hosts below, resolved now, plus HYPERNOVA_BOX_ALLOW, and everything else
#         refused. Names are resolved once, here: a service whose addresses move later is unreachable
#         until the next start.
#
# Both:
#   Out:  loopback, the DNS servers in /etc/resolv.conf, and replies to what came in. Refused at once
#         (icmp-admin-prohibited), so nothing hangs.
#   In:   the LAN listener's port (47323, or HYPERNOVA_LAN_PORT), where the daemon itself lets in only
#         private addresses and, past pairing, only phones with a device certificate; nothing else.
#   IPv6: dropped, except loopback.
set -euo pipefail
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
MODE="${1:-${HYPERNOVA_BOX_NETWORK:-internet}}"
SET=hypernova-box-allow
LOCAL_SET=hypernova-box-local
LAN_PORT="${HYPERNOVA_LAN_PORT:-47323}"
say() { echo "box: $*"; }

case "$MODE" in
  internet|allowlist) ;;
  *) say "firewall: the mode is internet or allowlist, not $MODE" >&2; exit 2 ;;
esac

# Start from nothing: the filter table only. Docker's own DNS rules (in the nat table, on a network of
# your own) stay as they are.
iptables -P INPUT ACCEPT
iptables -P OUTPUT ACCEPT
iptables -P FORWARD ACCEPT
iptables -F
iptables -X
ipset destroy "$SET" 2>/dev/null || true
ipset destroy "$LOCAL_SET" 2>/dev/null || true

# DNS: only the servers the container was given.
dns="$(awk '$1 == "nameserver" && $2 ~ /^[0-9.]+$/ { print $2 }' /etc/resolv.conf)"

iptables -A INPUT -i lo -j ACCEPT
iptables -A OUTPUT -o lo -j ACCEPT
iptables -A INPUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
iptables -A OUTPUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
iptables -A INPUT -p tcp --dport "$LAN_PORT" -j ACCEPT
for ns in $dns; do
  iptables -A OUTPUT -p udp -d "$ns" --dport 53 -j ACCEPT
  iptables -A OUTPUT -p tcp -d "$ns" --dport 53 -j ACCEPT
done

ipv6_off() {
  if command -v ip6tables >/dev/null && ip6tables -L -n >/dev/null 2>&1; then
    ip6tables -F
    ip6tables -A INPUT -i lo -j ACCEPT
    ip6tables -A OUTPUT -o lo -j ACCEPT
    ip6tables -P INPUT DROP
    ip6tables -P FORWARD DROP
    ip6tables -P OUTPUT DROP
  fi
}

if [ "$MODE" = internet ]; then
  ipset create "$LOCAL_SET" hash:net family inet
  for r in 10.0.0.0/8 172.16.0.0/12 192.168.0.0/16 169.254.0.0/16 100.64.0.0/10 127.0.0.0/8 0.0.0.0/8 224.0.0.0/4 240.0.0.0/4; do
    ipset add -exist "$LOCAL_SET" "$r"
  done
  # The gateway (the host's side of the bridge) and every network the container is on, whatever
  # range Docker gave them.
  gw="$(ip -4 route show default 2>/dev/null | awk '{ for (i = 1; i < NF; i++) if ($i == "via") { print $(i + 1); exit } }')"
  nets="$(ip -4 route show 2>/dev/null | awk '$1 != "default" && $1 ~ /^[0-9.]+(\/[0-9]+)?$/ { print $1 }' | sort -u)"
  for n in $gw $nets; do ipset add -exist "$LOCAL_SET" "$n"; done
  # On a network of your own, resolv.conf names Docker's 127.0.0.11, and its "# ExtServers: [...]" line
  # the servers Docker asks in turn; those that aren't the host's own (host(...)) may be asked from
  # this namespace, so they keep port 53, though they may be private addresses.
  ext="$(awk '/^# ExtServers:/ { for (i = 3; i <= NF; i++) { s = $i; gsub(/[][]/, "", s); if (s ~ /^[0-9.]+$/) print s } }' /etc/resolv.conf)"
  for ns in $ext; do
    iptables -A OUTPUT -p udp -d "$ns" --dport 53 -j ACCEPT
    iptables -A OUTPUT -p tcp -d "$ns" --dport 53 -j ACCEPT
  done
  dns="$(printf '%s\n%s\n' "$dns" "$ext" | awk 'NF' | sort -u)"
  # DNS to anything but the container's own resolvers is refused, before the public addresses open.
  iptables -A OUTPUT -p udp --dport 53 -j REJECT --reject-with icmp-admin-prohibited
  iptables -A OUTPUT -p tcp --dport 53 -j REJECT --reject-with icmp-admin-prohibited
  iptables -A OUTPUT -m set --match-set "$LOCAL_SET" dst -j REJECT --reject-with icmp-admin-prohibited
  iptables -A OUTPUT -j ACCEPT
  iptables -P INPUT DROP
  iptables -P FORWARD DROP
  iptables -P OUTPUT DROP
  ipv6_off

  # Proof: the gateway is refused by this firewall (its reject rule counts the try; else the box
  # doesn't start), and a public site answers (offline, only a note).
  hits() { iptables -nvxL OUTPUT | awk -v s="$LOCAL_SET" '$3 == "REJECT" && index($0, s) { print $1; exit }'; }
  if [ -n "$gw" ]; then
    before="$(hits)"
    curl -s --max-time 3 -o /dev/null "http://$gw:9/" || true
    after="$(hits)"
    if [ "${after:-0}" -le "${before:-0}" ]; then
      say "firewall: a try at the gateway $gw wasn't refused by the firewall, so local addresses aren't blocked" >&2
      exit 1
    fi
    checked="the gateway $gw refused"
  else
    checked="no gateway (no network?)"
  fi
  if curl -s --max-time 8 -o /dev/null https://example.com; then web=reachable; else web="not reachable (offline?)"; fi
  say "firewall: internet on: public addresses open; refused: the private and special ranges, the gateway and this container's networks ($(printf '%s' "$nets" | tr '\n' ' ' | sed 's/ $//')); DNS only to $(printf '%s' "${dns:-none}" | tr '\n' ' ' | sed 's/ $//'); in: port $LAN_PORT only; $checked, example.com $web"
  exit 0
fi

# ── allowlist ──
# Anthropic's API and sign-in, and Claude Code's own updates and reports; GitHub; npm; PyPI; Ubuntu's archive.
HOSTS=(
  api.anthropic.com console.anthropic.com claude.ai platform.claude.com downloads.claude.ai
  sentry.io statsig.com
  github.com api.github.com codeload.github.com objects.githubusercontent.com raw.githubusercontent.com
  release-assets.githubusercontent.com uploads.github.com
  registry.npmjs.org
  pypi.org files.pythonhosted.org
  archive.ubuntu.com security.ubuntu.com ports.ubuntu.com
)
ipset create "$SET" hash:net family inet

add() { ipset add -exist "$SET" "$1"; }
added=0
resolve() {
  local ips
  ips="$(dig +short +time=3 +tries=2 A "$1" 2>/dev/null | grep -E '^[0-9]+(\.[0-9]+){3}$' || true)"
  if [ -z "$ips" ]; then say "firewall: couldn't resolve $1; it stays unreachable until the next start"; return 0; fi
  for ip in $ips; do add "$ip"; added=$((added + 1)); done
}

# The lookups and GitHub's ranges come before the reject, while the rules so far hold nothing back.
# GitHub publishes its ranges (web, api, git); its other names are resolved like the rest.
meta="$(curl -fsS --max-time 10 https://api.github.com/meta 2>/dev/null || true)"
if [ -n "$meta" ]; then
  ranges="$(printf '%s' "$meta" | python3 -I -c 'import json,sys
d=json.load(sys.stdin)
print("\n".join(sorted({r for k in ("web","api","git") for r in d.get(k,[]) if ":" not in r})))' 2>/dev/null || true)"
  for r in $ranges; do add "$r"; added=$((added + 1)); done
else
  say "firewall: couldn't fetch GitHub's ranges; its names are resolved instead"
fi
for h in "${HOSTS[@]}"; do resolve "$h"; done

extra=0
for item in $(printf '%s' "${HYPERNOVA_BOX_ALLOW:-}" | tr ',' ' '); do
  if [[ "$item" =~ ^[0-9]+(\.[0-9]+){3}(/[0-9]{1,2})?$ ]]; then add "$item"; else resolve "$item"; fi
  extra=$((extra + 1))
done

iptables -A OUTPUT -m set --match-set "$SET" dst -j ACCEPT
iptables -A OUTPUT -j REJECT --reject-with icmp-admin-prohibited
iptables -P INPUT DROP
iptables -P FORWARD DROP
iptables -P OUTPUT DROP
ipv6_off

# Proof, as the reference does: a host that isn't allowed is refused (else the box doesn't start), and
# one that is answers (offline, only a note).
if curl -s --max-time 5 -o /dev/null https://example.com; then
  say "firewall: example.com is reachable, so the allowlist isn't working" >&2
  exit 1
fi
if curl -s --max-time 8 -o /dev/null https://api.github.com/zen; then gh=reachable; else gh="not reachable (offline?)"; fi
say "firewall: allowlist on: ${#HOSTS[@]} hosts and GitHub's ranges ($added addresses), $extra more from HYPERNOVA_BOX_ALLOW; in: port $LAN_PORT only; example.com refused, api.github.com $gh"
