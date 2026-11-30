#!/usr/bin/env bash
# Self-tests for scripts/third-party-licences.sh, in a scratch git repository (deleted afterwards), then a
# look inside the Linux tarball that the .deb and the Mac's packages are made from.
# Run from anywhere: scripts/test-third-party-licences.sh
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="$HERE/third-party-licences.sh"
repo=$(mktemp -d)
trap 'rm -rf "$repo"' EXIT
cd "$repo"
git init -q -b main
git config user.name test
git config user.email test@example.com
git config commit.gpgsign false

fails=0
ok() { echo "ok    $1"; }
bad() { echo "FAIL  $1"; fails=$((fails + 1)); }
same() { # <name> <want> <got>
  if [ "$2" = "$3" ]; then ok "$1"; else bad "$1: want '$2', got '$3'"; fi
}

ASSETS=android/app/src/main/assets
mkdir -p third_party/x "$ASSETS/legal"
export THIRD_PARTY_LICENCES_ROOT="$repo"

# ── Nothing to copy: nothing to do ──────────────────────────────────────────
git add -A; git commit -qm empty --allow-empty
same "an empty tree passes" "third-party licences: all there." "$("$SCRIPT" --check)"

# ── The APK's legal/ can't drift from THIRD-PARTY-NOTICES.md and third_party/ ─────────
echo 'MIT, somebody' > third_party/x/LICENSE-x
echo '| a row |' > THIRD-PARTY-NOTICES.md
out="$("$SCRIPT" --check 2>&1)" && rc=0 || rc=$?
same "--check fails on a third-party licence the APK lacks" 1 "$rc"
case "$out" in *"$ASSETS/legal/LICENSE-x"*) ok "--check names the missing licence" ;; *) bad "--check doesn't name it: $out" ;; esac
case "$out" in *"$ASSETS/legal/THIRD-PARTY-NOTICES.md"*) ok "--check names the third-party notices" ;; *) bad "--check doesn't name them: $out" ;; esac
"$SCRIPT" --fix > /dev/null
same "--fix copies the licence" "MIT, somebody" "$(cat "$ASSETS/legal/LICENSE-x")"
same "--fix copies the third-party notices" "| a row |" "$(cat "$ASSETS/legal/THIRD-PARTY-NOTICES.md")"
same "--check passes after" "third-party licences: all there." "$("$SCRIPT" --check)"
git add -A; git commit -qm 'legal copies'
same "--fix again copies nothing" "" "$("$SCRIPT" --fix)"
same "--fix again changes no file" "" "$(git status --porcelain)"
echo '| another row |' >> "$ASSETS/legal/THIRD-PARTY-NOTICES.md"
"$SCRIPT" --check > /dev/null 2>&1 && bad "--check passes with a copy changed" || ok "--check fails when a copy differs"
"$SCRIPT" --fix > /dev/null

# ── A third-party file in the assets has to say whose it is ─────────────────
mkdir -p "$ASSETS/new" "$ASSETS/mermaid"
echo 'code' > "$ASSETS/new/lib.js"
out="$("$SCRIPT" --check 2>&1)" && rc=0 || rc=$?
same "--check fails on an asset nobody declared" 1 "$rc"
case "$out" in *"new/lib.js"*) ok "--check names it" ;; *) bad "--check doesn't name it: $out" ;; esac
rm -r "$ASSETS/new"
echo 'code' > "$ASSETS/mermaid/mermaid.min.js"
out="$("$SCRIPT" --check 2>&1)" && rc=0 || rc=$?
same "--check fails on a known library with no licence" 1 "$rc"
case "$out" in *"$ASSETS/legal/LICENSE-mermaid"*) ok "--check names the licence" ;; *) bad "--check doesn't name it: $out" ;; esac
echo 'MIT, mermaid' > third_party/x/LICENSE-mermaid
echo 'bundled' > third_party/x/LICENSES-mermaid-bundled.txt
"$SCRIPT" --fix > /dev/null
same "--check passes once its licences are there" "third-party licences: all there." "$("$SCRIPT" --check)"

# ── The real Linux tarball: the .deb and the Mac's tarball and .pkg are made from it ─────────────
unset THIRD_PARTY_LICENCES_ROOT
listing="$(tar -tzf "$("$HERE/pack-linux.sh" | tail -n 1)")"
for f in THIRD-PARTY-NOTICES.md LICENSE-Apache-2.0.txt Fonts/OFL-JetBrainsMono.txt; do
  if printf '%s\n' "$listing" | grep -Eq "^[^/]+/$f\$"; then ok "the Linux tarball holds $f"; else bad "the Linux tarball has no $f"; fi
done

echo
if [ "$fails" -eq 0 ]; then echo "All passed."; else echo "$fails failed."; exit 1; fi
