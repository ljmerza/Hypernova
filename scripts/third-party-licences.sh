#!/usr/bin/env bash
# Keeps the APK's assets/legal/ the same as THIRD-PARTY-NOTICES.md and third_party/'s licences, and fails on a
# file in the APK's assets that asset_licence doesn't know, so a new third-party file can't go in without its
# licence.
#
#   scripts/third-party-licences.sh --check   list what's missing or differs; exit 1 if anything is (CI runs this)
#   scripts/third-party-licences.sh --fix     copy what's missing or differs; running it again changes nothing
#
# Checked by scripts/test-third-party-licences.sh.
set -euo pipefail
export LC_ALL=C
ROOT="${THIRD_PARTY_LICENCES_ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
LEGAL="android/app/src/main/assets/legal"

usage() { sed -n '6,7p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//' >&2; exit 2; }
[ $# -eq 1 ] || usage
MODE="$1"
case "$MODE" in --check|--fix) ;; *) usage ;; esac
cd "$ROOT"

# What assets/legal/ has to hold a copy of.
legal_sources() {
  [ ! -e THIRD-PARTY-NOTICES.md ] || echo THIRD-PARTY-NOTICES.md
  git ls-files -co --exclude-standard -- third_party | grep -E '/(LICENSE|OFL)[^/]*$' || true
}

# What a file in the APK's assets answers to: this project's own, or its licences in assets/legal/.
asset_licence() {
  local name="${1##*/}"
  case "$1" in
    legal/*|term/index.html|term/zoom.js|term-ghostty/index.html|mermaid/index.html|mermaid/render.js|mermaid/frames.js) echo own ;;
    term/xterm.js|term/xterm.css) echo LICENSE-xterm ;;
    term/addon-unicode-graphemes.js) echo LICENSE-addon-unicode-graphemes LICENSES-xterm-bundled.txt ;;
    term/addon-*.js) echo "LICENSE-${name%.js}" ;;
    term/JetBrainsMono.ttf) echo OFL-JetBrainsMono.txt ;;
    term-ghostty/ghostty-web.js) echo LICENSE-ghostty-web LICENSE-ghostty ;;
    mermaid/mermaid.min.js) echo LICENSE-mermaid LICENSES-mermaid-bundled.txt ;;
    *) echo unknown ;;
  esac
}

if [ "$MODE" = --fix ]; then
  while IFS= read -r source; do
    copy="$LEGAL/${source##*/}"
    if ! cmp -s "$source" "$copy"; then mkdir -p "$LEGAL"; cp "$source" "$copy"; echo "copied: $source to $LEGAL/"; fi
  done < <(legal_sources)
fi

# Both --check and what --fix leaves behind.
missing=0
while IFS= read -r source; do
  copy="$LEGAL/${source##*/}"
  if ! cmp -s "$source" "$copy"; then echo "differs from $source, or is missing: $copy"; missing=1; fi
done < <(legal_sources)
while IFS= read -r asset; do
  asset="${asset#android/app/src/main/assets/}"
  for licence in $(asset_licence "$asset"); do
    case "$licence" in
      own) ;;
      unknown) echo "whose is this asset? Say in asset_licence (scripts/third-party-licences.sh): $asset"; missing=1 ;;
      *) if [ ! -e "$LEGAL/$licence" ]; then echo "no licence for $asset: $LEGAL/$licence"; missing=1; fi ;;
    esac
  done
done < <(git ls-files -co --exclude-standard -- android/app/src/main/assets)
if [ "$missing" -ne 0 ]; then
  [ "$MODE" = --fix ] || echo "Run scripts/third-party-licences.sh --fix." >&2
  exit 1
fi
[ "$MODE" = --fix ] || echo "third-party licences: all there."
