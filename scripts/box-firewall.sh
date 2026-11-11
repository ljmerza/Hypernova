#!/bin/bash
# The box's outgoing allowlist (docs/LINUX.md, "The box"; docs/SECURITY-MODEL.md, "The box"), set up
# by box-entrypoint.sh as root at each start, in the container's own network namespace (it needs
# --cap-add NET_ADMIN). After the approach of Anthropic's reference devcontainer (init-firewall.sh in
# anthropics/claude-code): an ipset of addresses, resolved now, and everything else refused.
#
#   Out:  the allowed hosts below (any port), the DNS servers in /etc/resolv.conf, loopback, and
#         replies to what came in. Refused at once (icmp-admin-prohibited), so nothing hangs.
#   In:   the LAN listener's port (47323, or HYPERNOVA_LAN_PORT), where the daemon itself lets in only
#         private addresses and, past pairing, only phones with a device certificate; nothing else.
#   IPv6: dropped, except loopback.
#
# HYPERNOVA_BOX_ALLOW adds hosts, addresses or CIDR ranges (commas or spaces between). Names are
# resolved once, here: a service whose addresses move later is unreachable until the next start.
set -euo pipefail
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
SET=hypernova-box-allow
LAN_PORT="${HYPERNOVA_LAN_PORT:-47323}"
say() { echo "box: $*"; }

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

# Start from nothing: the filter table only. Docker's own DNS rules (in the nat table, on a network of
# your own) stay as they are.
iptables -P INPUT ACCEPT
iptables -P OUTPUT ACCEPT
iptables -P FORWARD ACCEPT
iptables -F
iptables -X
ipset destroy "$SET" 2>/dev/null || true
ipset create "$SET" hash:net family inet

add() { ipset add -exist "$SET" "$1"; }
added=0
resolve() {
  local ips
  ips="$(dig +short +time=3 +tries=2 A "$1" 2>/dev/null | grep -E '^[0-9]+(\.[0-9]+){3}$' || true)"
  if [ -z "$ips" ]; then say "firewall: couldn't resolve $1; it stays unreachable until the next start"; return 0; fi
  for ip in $ips; do add "$ip"; added=$((added + 1)); done
}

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
iptables -A OUTPUT -m set --match-set "$SET" dst -j ACCEPT
iptables -A OUTPUT -j REJECT --reject-with icmp-admin-prohibited
iptables -P INPUT DROP
iptables -P FORWARD DROP
iptables -P OUTPUT DROP

if command -v ip6tables >/dev/null && ip6tables -L -n >/dev/null 2>&1; then
  ip6tables -F
  ip6tables -A INPUT -i lo -j ACCEPT
  ip6tables -A OUTPUT -o lo -j ACCEPT
  ip6tables -P INPUT DROP
  ip6tables -P FORWARD DROP
  ip6tables -P OUTPUT DROP
fi

# Proof, as the reference does: a host that isn't allowed is refused (else the box doesn't start), and
# one that is answers (offline, only a note).
if curl -s --max-time 5 -o /dev/null https://example.com; then
  say "firewall: example.com is reachable, so the allowlist isn't working" >&2
  exit 1
fi
if curl -s --max-time 8 -o /dev/null https://api.github.com/zen; then gh=reachable; else gh="not reachable (offline?)"; fi
say "firewall: allowlist on: ${#HOSTS[@]} hosts and GitHub's ranges ($added addresses), $extra more from HYPERNOVA_BOX_ALLOW; in: port $LAN_PORT only; example.com refused, api.github.com $gh"
