#!/usr/bin/env bash
# Nebrio's server in one line, on Ubuntu or Debian (x86_64 or arm64) or on a Mac (Apple silicon or
# Intel), as the user who will run the agents (not root):
#
#   curl -fsSL https://ljmerza.github.io/Nebrio/get.sh | bash
#
# It downloads the latest release's server package from GitHub
# (nebrio-server-<tag>-linux.tar.gz, or on a Mac nebrio-server-<tag>-macos-<arch>.tar.gz) and
# runs its install script (scripts/install-linux.sh or install-macos.sh), which installs Node.js 24,
# the daemon, Claude Code and the service, and on Linux the system packages too (with sudo). Options
# after `bash -s --` go to that script (--no-claude, --yes):
#
#   curl -fsSL https://ljmerza.github.io/Nebrio/get.sh | bash -s -- --yes
#
# NEBRIO_TAG=v0.3.0 picks a release instead of the latest. Run again to update.
# Written for the bash a Mac ships, 3.2 (scripts/test-install-macos.sh runs it under that).
set -euo pipefail

REPO=ljmerza/Nebrio
die() { printf 'get.sh: %s\n' "$*" >&2; exit 1; }

# All of it in one function, called on the last line: a connection dropped during `curl | bash` runs nothing.
main() {
case "$(uname -s)" in
  Linux)
    ASSET='-linux\.tar\.gz'
    SCRIPT='install-linux.sh'
    MISSING="no server package on ${NEBRIO_TAG:-the latest release} of $REPO."
    TOOL_HINT='sudo apt-get install -y'
    ;;
  Darwin)
    # A Terminal under Rosetta says x86_64 on Apple silicon: ask the hardware.
    if [ "$(sysctl -n hw.optional.arm64 2>/dev/null || echo 0)" = 1 ]; then ARCH=arm64; else ARCH=x64; fi
    ASSET="-macos-$ARCH\\.tar\\.gz"
    SCRIPT='install-macos.sh'
    MISSING="no server package for a Mac ($ARCH) on ${NEBRIO_TAG:-the latest release} of $REPO. A release gets its Mac packages some minutes after it's published: try again soon, or see https://github.com/$REPO/releases."
    TOOL_HINT='install'
    ;;
  *) die "Nebrio's server runs on Linux and on a Mac (see docs/INSTALL.md for the other ways)." ;;
esac
[ "$(id -u)" -ne 0 ] || die "run it as the user who will run the agents, not root (it asks sudo for packages, on Linux)."
command -v curl >/dev/null || die "curl is missing: $TOOL_HINT curl"
command -v tar >/dev/null || die "tar is missing: $TOOL_HINT tar"

if [ -n "${NEBRIO_TAG:-}" ]; then
  api="https://api.github.com/repos/$REPO/releases/tags/$NEBRIO_TAG"
else
  api="https://api.github.com/repos/$REPO/releases/latest"
fi
url=$(curl -fsSL -H 'Accept: application/vnd.github+json' "$api" \
  | grep -o "\"browser_download_url\": *\"[^\"]*nebrio-server-[^\"]*$ASSET\"" \
  | head -1 | sed 's/.*"\(https[^"]*\)"$/\1/') || true
[ -n "$url" ] || die "$MISSING"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
printf '  Downloading %s\n' "${url##*/}"
curl -fsSL "$url" -o "$tmp/server.tar.gz"
tar -xzf "$tmp/server.tar.gz" -C "$tmp"
install=$(ls "$tmp"/nebrio-*/scripts/$SCRIPT 2>/dev/null | head -1)
[ -n "$install" ] || die "the package has no scripts/$SCRIPT."

# Piped into bash, this script's standard input is the script itself: the installer's questions
# read the terminal instead, when there is one.
if [ -t 0 ] || ! { : </dev/tty; } 2>/dev/null; then
  "$install" "$@"
else
  "$install" "$@" </dev/tty
fi

[ "$SCRIPT" = install-macos.sh ] && printf '\n  Open a new terminal first: that is what puts nebrio and claude on your PATH.\n'
[ "$SCRIPT" = install-linux.sh ] && printf '\n  Log out and back in first, or open a new SSH session: that is what puts nebrio and claude on your PATH.\n'
cat <<'EOF2'

  Next:
    claude            sign in to Claude Code once
    nebrio pair    a QR code for the phone (the client: nebrio-client-<tag>-android.apk on the releases page)
EOF2
}

main "$@"
