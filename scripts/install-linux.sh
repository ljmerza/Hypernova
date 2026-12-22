#!/usr/bin/env bash
# Installs Nebrio's server on Ubuntu or Debian: system packages, a recent
# enough Node.js, then hands over to Nebrio's own setup command.
set -euo pipefail

say() { local IFS=' '; printf '  %s\n' "$*"; }
die() { printf 'install-linux.sh: %s\n' "$*" >&2; exit 1; }
# Succeeds when $1 is a Node.js at or above the security floor
# (24.22.1+, 26.12.1+, or 27 and later).
node_ok() { [ -f "$1" ] && [ -x "$1" ] && "$1" -e "var v=String(process.versions.node).split('.').map(function(x){return parseInt(x,10)});var a=v[0],b=v[1],c=v[2];process.exit(a>=27||(a==26&&(b>12||(b==12&&c>=1)))||(a==24&&(b>22||(b==22&&c>=1)))?0:1)" 2>/dev/null; }

usage() {
  cat <<'EOF'
Installs Nebrio's server on this Linux machine (Ubuntu or Debian, x86_64
or arm64): installs the system packages it needs (asking sudo), makes sure a
recent enough Node.js is there (downloading one from nodejs.org into
Nebrio's own folder if not), then runs Nebrio's setup.

Usage:
scripts/install-linux.sh
scripts/install-linux.sh --from <dir>
scripts/install-linux.sh --from <file.tar.gz>

Options:
  --from <path>, --from=<path>
                    Where Nebrio's files are: a checkout of the repository,
                    an unpacked server package, its daemon folder, or a
                    package archive (.tar.gz or .tgz). Without it, the
                    checkout this script is in.
  --no-claude       Set up for Codex only.
  --no-integration  Leave the shell integration for later.
  --yes, -y         Ask no questions.
  -h, --help        Show this help.
EOF
}

# ── Options
FROM=""
YES=0
SETUP_FLAGS=()
while [ $# -gt 0 ]; do
  case $1 in
    --from)
      [ $# -ge 2 ] && [ -n "$2" ] || die "--from needs a path (a folder, or a .tar.gz or .tgz package)"
      FROM=$2
      shift 2
      continue
      ;;
    --from=*) FROM=${1#--from=} ;;
    --no-claude | --no-integration) SETUP_FLAGS+=("$1") ;;
    --yes | -y) YES=1 ;;
    -h | --help)
      usage
      exit 0
      ;;
    *)
      printf 'install-linux.sh: unknown option %s (try --help)\n' "$1" >&2
      exit 2
      ;;
  esac
  shift
done

# ── The machine
[ "$(uname -s)" = Linux ] || die "this script is for Linux; on a Mac, use scripts/install-macos.sh"
machine=$(uname -m)
case $machine in
  x86_64 | amd64) ARCH=x64 ;;
  aarch64 | arm64) ARCH=arm64 ;;
  *) die "this machine is $machine; only x86_64 and arm64 are supported" ;;
esac

# Prints the value of key $1 in the os-release file $2 (the last one wins),
# without running the file as shell code.
os_value() {
  local line val=""
  while IFS= read -r line || [ -n "$line" ]; do
    case $line in
      "$1="*)
        val=${line#*=}
        case $val in
          \"*\") val=${val#\"}; val=${val%\"} ;;
          \'*\') val=${val#\'}; val=${val%\'} ;;
        esac
        ;;
    esac
  done <"$2"
  printf '%s' "$val"
}

# A note when the os-release file $1 names neither Debian nor Ubuntu.
os_note() {
  local pretty w words=()
  [ -f "$1" ] && [ -r "$1" ] || return 0
  read -r -a words <<<"$(os_value ID "$1") $(os_value ID_LIKE "$1")"
  for w in "${words[@]}"; do
    case $w in debian | ubuntu) return 0 ;; esac
  done
  pretty=$(os_value PRETTY_NAME "$1")
  say "This script knows Ubuntu and Debian; on ${pretty:-this system} you may need to install"
  say "its packages by hand if the steps below fail."
  return 0
}
os_note /etc/os-release

uid=$(id -u)
if [ "$uid" = 0 ]; then
  if [ -n "${SUDO_USER:-}" ]; then
    die "this was started with sudo; run it as $SUDO_USER, without sudo (it asks sudo for the packages itself)"
  fi
  say "Running as root: the agents' sessions would have the whole server, and Claude Code refuses to skip permissions as root, so phone sessions can't use the Bypass mode."
  say "Safer: make a user for it and install there: adduser claude; loginctl enable-linger claude; su - claude"
fi

# ── WSL (Windows Subsystem for Linux): notes only, asks nothing.
# $1: the kernel's version file; $2: a folder that exists only under systemd.
wsl_hint() {
  local text="" rel="" rest="" distro=""
  if [ "${NEBRIO_WSL:-}" = 0 ] || [ "${NEBRIO_CONTAINER:-}" = 1 ]; then
    return 0
  fi
  text=$(cat -- "${1:-/proc/version}" 2>/dev/null) || text=""
  case $text in
    *"Linux version "*)
      rest=${text#*Linux version }
      rel=${rest%%[[:space:]]*}
      ;;
  esac
  case $rel in
    *microsoft* | *Microsoft*) ;;
    *)
      if [ "${NEBRIO_WSL:-}" != 1 ] && [ -z "${WSL_DISTRO_NAME:-}" ]; then
        return 0
      fi
      ;;
  esac
  distro=${WSL_DISTRO_NAME:-Ubuntu}
  say "This is WSL on Windows. Nebrio's support for it is experimental: see docs/INSTALL.md, \"Windows (experimental)\"."
  case $rel in
    *microsoft-standard* | *WSL2*) ;;
    *Microsoft*) say "This distribution runs on WSL 1, and Nebrio is meant for WSL 2. To convert it, run this in Windows PowerShell: wsl --set-version $distro 2" ;;
  esac
  if [ ! -d "${2:-/run/systemd/system}" ]; then
    say "WSL doesn't run systemd here, so Nebrio's background service can't be installed yet."
    say "To turn systemd on, put these two lines"
    say "    [boot]"
    say "    systemd=true"
    say "in /etc/wsl.conf (sudo nano /etc/wsl.conf), then run  wsl --shutdown  in PowerShell on Windows,"
    say "open $distro again and run this script again."
    say "Installing anyway: until then, start it with  nebrio run"
  fi
  say "WSL's default network (NAT) keeps this PC off your phone's Wi-Fi."
  say "Mirrored networking lets the phone in; that, and keeping WSL running with no window open, are in the guide."
  echo
  return 0
}
wsl_hint /proc/version /run/systemd/system

# ── Nebrio's state folder
if [ -n "${NEBRIO_SUPPORT:-}" ]; then
  SUPPORT=$NEBRIO_SUPPORT
else
  case ${XDG_DATA_HOME:-} in
    /*) DATA=$XDG_DATA_HOME ;;
    *) DATA=$HOME/.local/share ;;
  esac
  SUPPORT=$DATA/nebrio
  case ${XDG_STATE_HOME:-} in
    /*) STATE=$XDG_STATE_HOME ;;
    *) STATE=$HOME/.local/state ;;
  esac
  # This app was called Hypernova until 2.0: what's here of it is taken over first.
  # shellcheck source=scripts/from-hypernova.sh
  . "$(dirname -- "${BASH_SOURCE[0]}")/from-hypernova.sh"
  from_hypernova "$DATA/hypernova" "$SUPPORT" "$STATE/hypernova" "$STATE/nebrio" "$HOME/.local/bin/hypernova" || exit 1
fi
NODE_ROOT=${NEBRIO_NODE_ROOT:-$SUPPORT/node}
NODE_PATH_FILE=${NEBRIO_NODE_PATH:-$SUPPORT/node-path}
mkdir -p -- "$SUPPORT"
chmod 700 -- "$SUPPORT"

# ── 1. System packages
missing=()
need() { command -v "$1" >/dev/null 2>&1 || missing+=("$2"); }
need curl curl
need tar tar
need gzip gzip
need openssl openssl
need git git
need make build-essential
need g++ build-essential
need python3 python3
need ps procps
need lsof lsof
need sha256sum coreutils
[ -e /etc/ssl/certs/ca-certificates.crt ] || missing+=(ca-certificates)

if [ ${#missing[@]} -gt 0 ]; then
  list=$(printf '%s\n' "${missing[@]}" | LC_ALL=C sort -u | tr '\n' ' ')
  list=${list% }
  read -r -a packages <<<"$list"
  say "Installing system packages: $list"
  command -v apt-get >/dev/null 2>&1 || die "no apt-get here: install these yourself, then run this again: $list"
  as_root=()
  if [ "$uid" != 0 ]; then
    command -v sudo >/dev/null 2>&1 ||
      die "installing packages needs root, and there's no sudo: as root, run  apt-get install -y $list"
    as_root=(sudo)
  fi
  "${as_root[@]}" env DEBIAN_FRONTEND=noninteractive apt-get update -qq
  "${as_root[@]}" env DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends "${packages[@]}" >/dev/null
fi

# ── 2. Node.js
NODE=""
if [ -e "$NODE_PATH_FILE" ]; then
  recorded=$(head -n 1 -- "$NODE_PATH_FILE" 2>/dev/null) || recorded=""
  if node_ok "$recorded"; then NODE=$recorded; fi
fi
if [ -z "$NODE" ]; then
  found=$(command -v node 2>/dev/null) || found=""
  if [ -n "$found" ] && node_ok "$found"; then NODE=$found; fi
fi
if [ -z "$NODE" ]; then
  base=${NEBRIO_NODE_DIST:-https://nodejs.org/dist}/latest-v24.x
  sums=$(curl -fsSL "$base/SHASUMS256.txt") ||
    die "nodejs.org couldn't be reached to download Node.js; check this server's internet connection and run this again"

  # The first line naming this machine's Linux archive.
  want='^node-v([0-9.]+)-linux-'"$ARCH"'\.tar\.gz$'
  sum="" name="" version=""
  while IFS= read -r line || [ -n "$line" ]; do
    line=${line%$'\r'}
    case $line in *"  "*) ;; *) continue ;; esac
    if [[ ${line#*  } =~ $want ]]; then
      sum=${line%%  *}
      name=${line#*  }
      version=v${BASH_REMATCH[1]}
      break
    fi
  done <<<"$sums"
  [ -n "$name" ] || die "nodejs.org has no Node.js 24 for linux-$ARCH"

  say "Downloading Node.js $version from nodejs.org..."
  tmp=$(mktemp -d)
  # On failure: remove the temporary folder, end with the command's status.
  in_tmp() { "$@" || { rc=$?; rm -rf -- "$tmp"; exit "$rc"; }; }
  in_tmp curl -fsSL "$base/$name" -o "$tmp/$name"
  got=$(in_tmp sha256sum "$tmp/$name")
  got=${got%% *}
  if [ "$got" != "$sum" ]; then
    rm -rf -- "$tmp"
    die "the download of $name didn't match nodejs.org's checksum, so it was thrown away; please try again"
  fi
  in_tmp mkdir -p -- "$NODE_ROOT/$version" "$(dirname -- "$NODE_PATH_FILE")"
  in_tmp tar -xzf "$tmp/$name" -C "$NODE_ROOT/$version" --strip-components=1 --no-same-owner
  rm -rf -- "$tmp"

  NODE=$NODE_ROOT/$version/bin/node
  node_ok "$NODE" ||
    die "Node.js $version doesn't run on this machine, or is older than the floor of 24.22.1 (it was left in $NODE_ROOT/$version)"
  (umask 077 && printf '%s\n' "$NODE" >"$NODE_PATH_FILE")
  chmod 600 -- "$NODE_PATH_FILE"
fi
say "Node.js $("$NODE" --version) at $NODE"

# ── 3. Nebrio's files
if [ -z "$FROM" ]; then
  here=${BASH_SOURCE[0]:-}
  if [ -n "$here" ] && [ -e "$(dirname -- "$here")/../daemon/package.json" ]; then
    FILES=$(CDPATH='' cd -- "$(dirname -- "$here")/.." && pwd)
  else
    die "say where Nebrio's daemon is with --from <repository folder or tarball>: download the server package nebrio-server-<tag>-linux.tar.gz from https://github.com/ljmerza/Nebrio/releases/latest"
  fi
else
  case $FROM in
    *.tar.gz | *.tgz)
      [ -f "$FROM" ] || die "there's no such file: $FROM"
      unpacked=$(mktemp -d)
      tar -xzf "$FROM" -C "$unpacked" --no-same-owner
      FILES=$(find "$unpacked" -mindepth 1 -maxdepth 1 -type d | LC_ALL=C sort | head -n 1)
      [ -n "$FILES" ] || die "$FROM doesn't hold Nebrio's daemon (no folder inside)"
      ;;
    *) FILES=$FROM ;;
  esac
fi

if [ -e "$FILES/daemon/package.json" ]; then
  DAEMON=$FILES/daemon
elif [ -e "$FILES/package.json" ]; then
  DAEMON=$FILES
else
  die "$FILES doesn't hold Nebrio's daemon (no daemon/package.json or package.json there)"
fi

# ── 4. Setup
setup=(setup --from "$DAEMON" "${SETUP_FLAGS[@]}")
[ "$YES" = 0 ] || setup+=(--yes)
echo
exec "$NODE" --disable-warning=ExperimentalWarning "$DAEMON/src/cli/nebrio.ts" "${setup[@]}"
