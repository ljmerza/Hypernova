#!/bin/bash
# An isolated session's firewall, run as root in the container's own network namespace (docs/SECURITY-MODEL.md,
# "Isolated sessions").
#
#   firewall.sh internet   public resolvers only; every private and special range refused, the server's own
#                          addresses and the home's public addresses too.
#   firewall.sh lan        "Allow local network": the LAN (10/8, 192.168/16) is open, this server's own addresses
#                          on it (ISO_HOST_ADDRS) too, like any machine there, but for Hypernova's own ports
#                          (ISO_OWN_PORTS), refused on every address of the server, and NFS, rpcbind, mountd and
#                          SMB, refused everywhere on the LAN. The server's addresses off the LAN, Docker's ranges
#                          (172.16/12, the session's gateway among them), loopback, link-local, CGNAT and
#                          multicast stay refused.
#   firewall.sh public A,B replaces the home's public addresses (ISO_HOME_PUBLIC at start) while running.
#
# In both modes: the refused ranges are checked before DNS, nothing comes in, and IPv6 fails closed.
# A try at the gateway must be refused, or the session doesn't start.
set -euo pipefail
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
MODE="${1:-internet}"
LOCAL_SET=iso-local
HOST_SET=iso-host
SELF_SET=iso-self
PUBLIC_SET=iso-public
say() { echo "iso-fw: $*"; }
die() { echo "iso-fw: $*" >&2; exit 1; }

valid_v4() { [[ "$1" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}(/[0-9]{1,2})?$ ]]; }
valid_port() { [[ "$1" =~ ^[0-9]{1,5}$ ]] && [ "$1" -ge 1 ] && [ "$1" -le 65535 ]; }
list() { printf '%s' "${1:-}" | tr ',' ' '; }
add_to() { if valid_v4 "$2"; then ipset add -exist "$1" "$2"; fi; }

if [ "$MODE" = public ]; then
  ipset create "$PUBLIC_SET-new" hash:net family inet -exist
  ipset flush "$PUBLIC_SET-new"
  for a in $(list "${2:-}"); do add_to "$PUBLIC_SET-new" "$a"; done
  ipset swap "$PUBLIC_SET-new" "$PUBLIC_SET"
  ipset destroy "$PUBLIC_SET-new"
  say "public: $(ipset list "$PUBLIC_SET" | sed -n '/^Members:/,$p' | sed 1d | wc -l) address(es)"
  exit 0
fi

case "$MODE" in internet|lan) ;; *) die "mode is internet or lan, not $MODE" ;; esac

iptables -P INPUT ACCEPT; iptables -P OUTPUT ACCEPT; iptables -P FORWARD ACCEPT
iptables -F; iptables -X
for s in "$LOCAL_SET" "$HOST_SET" "$SELF_SET" "$PUBLIC_SET"; do ipset destroy "$s" 2>/dev/null || true; done

is_private() {
  case "$1" in
    10.*|192.168.*|127.*|169.254.*|0.*) return 0 ;;
    172.1[6-9].*|172.2[0-9].*|172.3[01].*) return 0 ;;
    100.6[4-9].*|100.[7-9][0-9].*|100.1[01][0-9].*|100.12[0-7].*) return 0 ;;
  esac
  return 1
}

# IPv6 first, and closed: with IPv6 on here and no way to filter it, don't start.
v6on=0
if [ "$(cat /proc/sys/net/ipv6/conf/all/disable_ipv6 2>/dev/null || echo 1)" = 0 ]; then
  for f in /proc/sys/net/ipv6/conf/*/disable_ipv6; do
    case "$f" in */lo/*) continue ;; esac
    [ "$(cat "$f")" = 0 ] && v6on=1
  done
fi
if ip6tables -F 2>/dev/null; then
  ip6tables -A INPUT -i lo -j ACCEPT
  ip6tables -A OUTPUT -o lo -j ACCEPT
  ip6tables -P INPUT DROP; ip6tables -P FORWARD DROP; ip6tables -P OUTPUT DROP
  v6="dropped"
elif [ "$v6on" = 1 ]; then
  die "IPv6 is on here and ip6tables can't be set: not starting"
else
  v6="off"
fi

iptables -A INPUT -i lo -j ACCEPT
iptables -A OUTPUT -o lo -j ACCEPT
iptables -A INPUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
iptables -A OUTPUT -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT

ipset create "$LOCAL_SET" hash:net family inet
always=(172.16.0.0/12 169.254.0.0/16 100.64.0.0/10 127.0.0.0/8 0.0.0.0/8 224.0.0.0/4 240.0.0.0/4)
if [ "$MODE" = internet ]; then always+=(10.0.0.0/8 192.168.0.0/16); fi
for r in "${always[@]}"; do ipset add -exist "$LOCAL_SET" "$r"; done
gw="$(ip -4 route show default 2>/dev/null | awk '{ for (i = 1; i < NF; i++) if ($i == "via") { print $(i + 1); exit } }')"
nets="$(ip -4 route show 2>/dev/null | awk '$1 != "default" && $1 ~ /^[0-9.]+(\/[0-9]+)?$/ { print $1 }' | sort -u)"
for n in $gw $nets; do ipset add -exist "$LOCAL_SET" "$n"; done

# The home's own public addresses: the router's NAT hairpin would turn a connection to them into one from the LAN.
ipset create "$PUBLIC_SET" hash:net family inet
for a in $(list "${ISO_HOME_PUBLIC:-}"); do add_to "$PUBLIC_SET" "$a"; done

# The server's own addresses: every one in the self set, for Hypernova's own ports. The host set is refused whole:
# all of them on the internet only; with the local network, those off the LAN (its LAN ones are open like any machine).
on_lan() { case "$1" in 10.*|192.168.*) return 0 ;; esac; return 1; }
ipset create "$HOST_SET" hash:ip family inet
ipset create "$SELF_SET" hash:ip family inet
for a in $(list "${ISO_HOST_ADDRS:-}"); do
  add_to "$SELF_SET" "$a"
  if [ "$MODE" = internet ] || ! on_lan "$a"; then add_to "$HOST_SET" "$a"; fi
done

# DNS: the container's resolvers, public ones only in internet mode.
dns=""
for ns in $(awk '$1 == "nameserver" && $2 ~ /^[0-9.]+$/ { print $2 }' /etc/resolv.conf); do
  if [ "$MODE" = internet ] && is_private "$ns"; then say "resolver $ns is private: refused"; continue; fi
  dns="$dns $ns"
done
[ -n "${dns// }" ] || die "no usable resolver"

if [ "$MODE" = lan ]; then
  own=0
  for p in $(list "${ISO_OWN_PORTS:-}"); do valid_port "$p" && own=1; done
  [ "$own" = 1 ] || die "no own ports given: the server isn't opened without them"
  for p in $(list "${ISO_OWN_PORTS:-}"); do
    valid_port "$p" || continue
    iptables -A OUTPUT -p tcp -m set --match-set "$SELF_SET" dst --dport "$p" -j REJECT --reject-with icmp-admin-prohibited
    iptables -A OUTPUT -p udp -m set --match-set "$SELF_SET" dst --dport "$p" -j REJECT --reject-with icmp-admin-prohibited
  done
  for p in 111 2049 20048 445 139; do
    iptables -A OUTPUT -p tcp -d 192.168.0.0/16 --dport "$p" -j REJECT --reject-with tcp-reset
    iptables -A OUTPUT -p tcp -d 10.0.0.0/8 --dport "$p" -j REJECT --reject-with tcp-reset
  done
  for p in 111 2049 20048 137 138; do
    iptables -A OUTPUT -p udp -d 192.168.0.0/16 --dport "$p" -j REJECT --reject-with icmp-admin-prohibited
    iptables -A OUTPUT -p udp -d 10.0.0.0/8 --dport "$p" -j REJECT --reject-with icmp-admin-prohibited
  done
fi
# Every refused set comes before the resolvers, so no resolver in them is ever let through.
iptables -A OUTPUT -m set --match-set "$HOST_SET" dst -j REJECT --reject-with icmp-admin-prohibited
iptables -A OUTPUT -m set --match-set "$PUBLIC_SET" dst -j REJECT --reject-with icmp-admin-prohibited
iptables -A OUTPUT -m set --match-set "$LOCAL_SET" dst -j REJECT --reject-with icmp-admin-prohibited
for ns in $dns; do
  iptables -A OUTPUT -p udp -d "$ns" --dport 53 -j ACCEPT
  iptables -A OUTPUT -p tcp -d "$ns" --dport 53 -j ACCEPT
done
iptables -A OUTPUT -p udp --dport 53 -j REJECT --reject-with icmp-admin-prohibited
iptables -A OUTPUT -p tcp --dport 53 -j REJECT --reject-with icmp-admin-prohibited
iptables -A OUTPUT -j ACCEPT
iptables -P INPUT DROP; iptables -P FORWARD DROP; iptables -P OUTPUT DROP

# Proof: a try at the gateway is refused, else don't start. Counted over the local set's rule and the host set's:
# while another session runs, Docker's bridge is up and its gateway is one of the server's own addresses too, so
# the host set's rule, which comes first, is the one that refuses it.
hits() { iptables -nvxL OUTPUT | awk -v l="$LOCAL_SET" -v h="$HOST_SET" '$3 == "REJECT" && (index($0, l) || index($0, h)) { n += $1 } END { print n + 0 }'; }
if [ -n "$gw" ]; then
  before="$(hits)"; curl -s --max-time 3 -o /dev/null "http://$gw:9/" || true; after="$(hits)"
  [ "${after:-0}" -gt "${before:-0}" ] || die "a try at the gateway $gw wasn't refused"
fi
say "$MODE: resolvers$dns; IPv6 $v6; gateway $gw refused"
