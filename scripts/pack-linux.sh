#!/usr/bin/env bash
# Modified by Leonardo Merza, 2026. See NOTICE.
# Builds the Linux server package: dist/linux/hypernova-<version>.tar.gz in
# the repository this script sits in (the parent of its scripts/ folder).
#
# Prints the archive's absolute path on stdout and nothing else; any other
# message goes to stderr. Takes no arguments; any given are ignored.
set -euo pipefail

# A set CDPATH can make `cd` print, which would spoil stdout.
unset CDPATH

die() {
	printf 'pack-linux: %s\n' "$*" >&2
	exit 1
}

# The repository's logical path (links in it kept, ".." gone): callers
# compare and copy the printed archive path as it is.
script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
repo=$(dirname -- "$script_dir")

# The version: the first line of daemon/package.json that starts with exactly
# two spaces and "version": ", up to the next quote. Not parsed as JSON.
read_version() {
	local line prefix='  "version": "'
	while IFS= read -r line || [[ -n $line ]]; do
		if [[ $line == "$prefix"* ]]; then
			line=${line#"$prefix"}
			printf '%s\n' "${line%%\"*}"
			return 0
		fi
	done <"$1"
	return 1
}

[[ -f $repo/daemon/package.json ]] || die "missing: $repo/daemon/package.json"
version=$(read_version "$repo/daemon/package.json") ||
	die "no '  \"version\": \"...' line in $repo/daemon/package.json"
[[ -n $version && $version != */* && $version != . && $version != .. ]] ||
	die "unusable version '$version' in $repo/daemon/package.json"

top=hypernova-$version
out_dir=$repo/dist/linux
archive=$out_dir/$top.tar.gz

# Archive path => repository path, for every single file that goes in.
files=(
	"daemon/package.json=daemon/package.json"
	"daemon/package-lock.json=daemon/package-lock.json"
	"Fonts/JetBrainsMono.ttf=android/app/src/main/res/font/jetbrains_mono.ttf"
	"Fonts/OFL-JetBrainsMono.txt=third_party/fonts/OFL-JetBrainsMono.txt"
	"LICENSE=LICENSE"
	"NOTICE=NOTICE"
	"THIRD-PARTY-NOTICES.md=THIRD-PARTY-NOTICES.md"
	"CHANGES.md=CHANGES.md"
	"scripts/install-linux.sh=scripts/install-linux.sh"
)

# Check every input before making anything, so a failure leaves nothing new.
missing=0
for pair in "${files[@]}"; do
	src=$repo/${pair#*=}
	[[ -f $src ]] || { printf 'pack-linux: missing: %s\n' "$src" >&2; missing=1; }
done
[[ -d $repo/daemon/src ]] || { printf 'pack-linux: missing: %s/\n' "$repo/daemon/src" >&2; missing=1; }
((missing == 0)) || exit 1

# Scratch space and a half-written archive are removed however we end.
stage=''
partial=''
cleanup() {
	[[ -z $stage ]] || rm -rf -- "$stage"
	[[ -z $partial ]] || rm -f -- "$partial"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

stage=$(mktemp -d "${TMPDIR:-/tmp}/hypernova-pack.XXXXXX")
root=$stage/$top

# Plain mkdir and cp (no -p): modes follow the umask, times are not kept.
mkdir "$root" "$root/daemon" "$root/Fonts" "$root/scripts"
cp -RP -- "$repo/daemon/src" "$root/daemon/src"
for pair in "${files[@]}"; do
	cp -- "$repo/${pair#*=}" "$root/${pair%%=*}"
done
if [[ -f $repo/docs/LINUX.md ]]; then
	cp -- "$repo/docs/LINUX.md" "$root/README.md"
fi

# Owner and group 0, with whichever options this tar understands.
tar_version=$(tar --version 2>/dev/null || true)
if [[ $tar_version == *bsdtar* ]]; then
	owner_opts=(--no-xattrs --no-mac-metadata --uid 0 --gid 0 --uname root --gname root)
else
	owner_opts=(--owner=0 --group=0 --numeric-owner)
fi

# Write next to the final name, then move it over in one step, so an old
# archive is only ever replaced by a complete new one.
mkdir -p -- "$out_dir"
partial=$out_dir/.$top.tar.gz.partial.$$
(cd -- "$stage" && COPYFILE_DISABLE=1 tar "${owner_opts[@]}" -czf "$partial" "$top") >&2
mv -f -- "$partial" "$archive"
partial=''

printf '%s\n' "$archive"
