#!/usr/bin/env bash
# Nebrio's server on a Mac (Apple silicon or Intel, macOS 13.5 or later, which Node.js 24 needs),
# command line only, for Claude Code, Codex or both. See docs/INSTALL.md, "On a Mac".
# Written for the bash a Mac ships, 3.2: scripts/test-install-macos.sh runs it under that.
#
#   scripts/install-macos.sh                        from the repository or package this script is in
#   scripts/install-macos.sh --from <dir>           a checkout, or an unpacked package
#   scripts/install-macos.sh --from <file.tar.gz>   a package (scripts/pack-macos.sh makes one)
#
# Options: --no-claude (don't install Claude Code: Codex alone), --no-integration (leave the hooks and
# the shell function for later), --yes (no questions).
#
# What it does, as the user who will run Claude Code (never root, and it needs no sudo):
#   1. Node.js 24 from nodejs.org, checked against nodejs.org's SHASUMS256.txt, into
#      ~/Library/Application Support/Nebrio/node (nothing outside Nebrio's folder);
#   2. then `nebrio setup`, which installs the daemon, Claude Code (Anthropic's installer), the
#      hooks, the shell integration and the LaunchAgent.
# node-pty, the terminal module, comes prebuilt for both of a Mac's processors, so nothing is
# compiled. Apple's Command Line Tools are only needed for git, or if that prebuilt module won't load.
# Nothing listens on a public port: phones use the local route (47323, mutual TLS) on your network.
# ── Options: read the command line, and the two helpers the rest uses (say, die).
set -euo pipefail

# say <words...>: two spaces, the words joined by single spaces, a newline, on stdout.
say() {
  local IFS=' '
  printf '  %s\n' "$*"
}

# die <words...>: the script's name and the words on stderr, then stop with status 1.
die() {
  local IFS=' '
  printf 'install-macos.sh: %s\n' "$*" >&2
  exit 1
}

# opts_help: prints this script's opening block of comments (line 2 to the last line of the first
# run of # lines), each without its "#" and one space after it.
opts_help() {
  local opts_n=0 opts_line
  while IFS= read -r opts_line || [ -n "$opts_line" ]; do
    opts_n=$((opts_n + 1))
    if [ "$opts_n" -eq 1 ]; then continue; fi
    case $opts_line in
      # This part's own first line ends the opening block, which comes right before it.
      '# ── Options: '*) break ;;
      '#'*) ;;
      *) break ;;
    esac
    opts_line=${opts_line#\#}
    printf '%s\n' "${opts_line# }"
  done <"$0"
}

FROM=""
YES=0
SETUP_ARGS=()
while [ "$#" -gt 0 ]; do
  case $1 in
    --from)
      if [ "$#" -lt 2 ] || [ -z "$2" ]; then die "--from needs a path (a folder, or a .tar.gz or .tgz package)"; fi
      FROM=$2
      shift
      ;;
    --from=*)
      FROM=${1#--from=}
      if [ -z "$FROM" ]; then die "--from needs a path (a folder, or a .tar.gz or .tgz package)"; fi
      ;;
    --no-claude | --no-integration) SETUP_ARGS[${#SETUP_ARGS[@]}]=$1 ;;
    --yes | -y) YES=1 ;;
    -h | --help)
      opts_help
      exit 0
      ;;
    *)
      printf 'install-macos.sh: unknown option %s (try --help)\n' "$1" >&2
      exit 2
      ;;
  esac
  shift
done

# ── The computer: a Mac, its processor, not root, and Apple's developer tools.
[ "$(uname -s)" = "Darwin" ] || die "this script is for a Mac. On Linux, use scripts/install-linux.sh."
# A Terminal under Rosetta says x86_64 on Apple silicon: ask the hardware, so Node.js is the native one.
if [ "$(sysctl -n hw.optional.arm64 2>/dev/null || echo 0)" = 1 ]; then
  ARCH=arm64
else
  case "$(uname -m)" in
    x86_64) ARCH=x64 ;;
    arm64) ARCH=arm64 ;;
    *) die "Nebrio is built for x86_64 and arm64; this Mac is $(uname -m)." ;;
  esac
fi
# A LaunchAgent belongs to the person at the screen, and the daemon and Claude Code run as that person.
[ "$(id -u)" -ne 0 ] || die "run this as the user who will run the agents, without sudo: a Mac's install needs no root."

# Apple's Command Line Tools. Not needed for the terminal module, which comes prebuilt, so the install
# goes on either way; but /usr/bin/git only offers to install them until they're there.
if ! xcode-select -p >/dev/null 2>&1 && [ ! -x /opt/homebrew/bin/git ] && [ ! -x /usr/local/bin/git ]; then
  say "Apple's Command Line Tools aren't installed. Nebrio doesn't need them to install (its terminal"
  say "module comes prebuilt), but git does, and Claude Code and the app's git views use git. To add them:"
  say "    xcode-select --install"
  say "They'd also be what's needed to build the terminal module, if the prebuilt one ever won't load."
  echo
fi

# ── Nebrio's folders: its support folder (made here, private), and where Node.js goes.
SUPPORT=${NEBRIO_SUPPORT:-"$HOME/Library/Application Support/Nebrio"}
if [ -z "${NEBRIO_SUPPORT:-}" ]; then
  # This app was called Hypernova until 2.0: what's here of it is taken over first.
  # shellcheck source=scripts/from-hypernova.sh
  . "$(dirname -- "${BASH_SOURCE[0]}")/from-hypernova.sh"
  from_hypernova "$HOME/Library/Application Support/Hypernova" "$SUPPORT" "$HOME/Library/Logs/Hypernova" "$HOME/Library/Logs/Nebrio" "$HOME/.local/bin/hypernova" || exit 1
fi
NODE_ROOT=${NEBRIO_NODE_ROOT:-"$SUPPORT/node"}
NODE_PATH_FILE=${NEBRIO_NODE_PATH:-"$SUPPORT/node-path"}

mkdir -p -- "$SUPPORT" || die "couldn't make $SUPPORT"
# No `--` after chmod's mode: a Mac's chmod takes it for a file.
chmod 700 "$SUPPORT" || die "couldn't make $SUPPORT private (mode 700)"

# ── Node.js: use a recent enough one, or download one from nodejs.org.
# Sets NODE. Written for bash 3.2.

# Succeeds when $1 is a Node.js at or above the security floor
# (24.22.1+, 26.12.1+, or 27 and later).
node_ok() { [ -f "$1" ] && [ -x "$1" ] && "$1" -e "var v=String(process.versions.node).split('.').map(function(x){return parseInt(x,10)});var a=v[0],b=v[1],c=v[2];process.exit(a>=27||(a==26&&(b>12||(b==12&&c>=1)))||(a==24&&(b>22||(b==22&&c>=1)))?0:1)" 2>/dev/null; }

NODE=""
# 1. The Node.js recorded by an earlier install.
if [ -e "$NODE_PATH_FILE" ]; then
  nstep_rec=$(head -n 1 -- "$NODE_PATH_FILE" 2>/dev/null) || nstep_rec=""
  if node_ok "$nstep_rec"; then NODE=$nstep_rec; fi
fi
# 2. The node on PATH.
if [ -z "$NODE" ]; then
  nstep_found=$(command -v node 2>/dev/null) || nstep_found=""
  if [ -n "$nstep_found" ] && node_ok "$nstep_found"; then NODE=$nstep_found; fi
fi
# 3. Download the newest 24.x, checked against nodejs.org's checksums.
if [ -z "$NODE" ]; then
  nstep_base=${NEBRIO_NODE_DIST:-https://nodejs.org/dist}/latest-v24.x
  nstep_sums=$(curl -fsSL "$nstep_base/SHASUMS256.txt") ||
    die "nodejs.org couldn't be reached to download Node.js; check this Mac's internet connection and run this again"

  nstep_want='^node-v([0-9.]+)-darwin-'"$ARCH"'\.tar\.gz$'
  nstep_sum="" nstep_name="" nstep_version=""
  while IFS= read -r nstep_line || [ -n "$nstep_line" ]; do
    nstep_line=${nstep_line%$'\r'}
    case $nstep_line in *"  "*) ;; *) continue ;; esac
    nstep_file=${nstep_line#*  }
    if [[ $nstep_file =~ $nstep_want ]]; then
      nstep_sum=${nstep_line%%  *}
      nstep_name=$nstep_file
      nstep_version=v${BASH_REMATCH[1]}
      break
    fi
  done <<<"$nstep_sums"
  [ -n "$nstep_name" ] || die "nodejs.org has no Node.js 24 for darwin-$ARCH"

  say "Downloading Node.js $nstep_version from nodejs.org..."
  nstep_tmp=$(mktemp -d)
  # A failing step removes the temporary folder and ends with its own status.
  curl -fsSL "$nstep_base/$nstep_name" -o "$nstep_tmp/$nstep_name" ||
    { nstep_rc=$?; rm -rf -- "$nstep_tmp"; exit "$nstep_rc"; }
  nstep_got=$(shasum -a 256 "$nstep_tmp/$nstep_name") ||
    { nstep_rc=$?; rm -rf -- "$nstep_tmp"; exit "$nstep_rc"; }
  nstep_got=${nstep_got%% *}
  if [ "$nstep_got" != "$nstep_sum" ]; then
    rm -rf -- "$nstep_tmp"
    die "the download of $nstep_name didn't match nodejs.org's checksum, so it was thrown away; please try again"
  fi
  mkdir -p -- "$NODE_ROOT/$nstep_version" "$(dirname -- "$NODE_PATH_FILE")" ||
    { nstep_rc=$?; rm -rf -- "$nstep_tmp"; exit "$nstep_rc"; }
  tar -xzf "$nstep_tmp/$nstep_name" -C "$NODE_ROOT/$nstep_version" --strip-components=1 --no-same-owner ||
    { nstep_rc=$?; rm -rf -- "$nstep_tmp"; exit "$nstep_rc"; }
  rm -rf -- "$nstep_tmp"

  NODE=$NODE_ROOT/$nstep_version/bin/node
  if ! node_ok "$NODE"; then
    nstep_mac=$(sw_vers -productVersion 2>/dev/null) || nstep_mac=""
    die "Node.js $nstep_version doesn't run on this Mac, or is older than the floor of 24.22.1 (it was left in $NODE_ROOT/$nstep_version). Node.js 24 needs macOS 13.5 or later (this is ${nstep_mac:-unknown})."
  fi
  (umask 077 && printf '%s\n' "$NODE" >"$NODE_PATH_FILE")
  chmod 600 "$NODE_PATH_FILE"
fi
say "Node.js $("$NODE" --version) at $NODE"

# ── Nebrio's files: find them (unpacking a package), then hand over to `nebrio setup`.

# 1. No --from: the checkout or unpacked package this script's scripts/ folder is in.
if [ -z "$FROM" ]; then
  dmn_here=$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P) || dmn_here=""
  dmn_up=""
  if [ -n "$dmn_here" ]; then
    dmn_up=$(CDPATH='' cd -- "$dmn_here/.." && pwd -P) || dmn_up=""
  fi
  if [ -n "$dmn_up" ] && [ -f "$dmn_up/daemon/package.json" ]; then
    FROM=$dmn_up
  else
    die "say where the daemon is: --from <repository folder or package> (a release's nebrio-server-<tag>-macos-$ARCH.tar.gz: https://github.com/ljmerza/Nebrio/releases/latest)."
  fi
fi

# 2. A package: unpack it into a folder of its own, which stays (setup reads from it later).
case $FROM in
  *.tar.gz | *.tgz)
    [ -f "$FROM" ] || die "no file $FROM"
    dmn_tmp=$(mktemp -d) || die "couldn't make a temporary folder to unpack $FROM into"
    tar -xzf "$FROM" -C "$dmn_tmp" --no-same-owner || die "couldn't unpack $FROM (is it a Nebrio package?)"
    dmn_top=""
    for dmn_entry in "$dmn_tmp"/*; do
      if [ -d "$dmn_entry" ]; then
        dmn_top=$dmn_entry
        break
      fi
    done
    [ -n "$dmn_top" ] || die "$FROM holds no folder: it isn't a Nebrio package."
    FROM=$dmn_top
    ;;
esac

# 3. The daemon's folder: daemon/ in a checkout or package, or the folder itself.
if [ -f "$FROM/daemon/package.json" ]; then
  DAEMON=$FROM/daemon
elif [ -f "$FROM/package.json" ]; then
  DAEMON=$FROM
else
  die "$FROM doesn't hold Nebrio's server."
fi

# 4. A browser's download flag would make macOS stop node and its modules; it's fine when it's absent.
xattr -dr com.apple.quarantine "$FROM" 2>/dev/null || true

# 5. --yes goes last.
if [ "$YES" -eq 1 ]; then SETUP_ARGS[${#SETUP_ARGS[@]}]=--yes; fi

echo
exec "$NODE" --disable-warning=ExperimentalWarning "$DAEMON/src/cli/nebrio.ts" setup --from "$DAEMON" ${SETUP_ARGS[@]+"${SETUP_ARGS[@]}"}
