#!/usr/bin/env bash
# Computes the next release version from the repository's tags.
#
#   stable:  vX.Y.Z    -> highest X.Y.Z seen in any tag (preview tags count by their first three
#                         parts), third digit + 1. The preview point is ignored. First release: 0.0.1
#   preview: vX.Y.Z.N  -> X.Y.Z is that same highest base, N = last preview of that base + 1.
#                         First preview before any stable release: 0.0.0.1
#
# Usage: next-version.sh stable|preview
# Prints KEY=VALUE lines (for $GITHUB_OUTPUT):
#   version, tag, previous_tag (changelog start, may be empty), version_code, marketing_version
set -euo pipefail

mode="${1:?usage: next-version.sh stable|preview}"
[[ "$mode" == stable || "$mode" == preview ]] || { echo "mode must be stable or preview" >&2; exit 2; }

tags="$(git tag -l 'v*' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+(\.[0-9]+)?$' || true)"
stable_tags="$(grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' <<<"$tags" || true)"

latest_any="$(sort -V <<<"$tags" | sed '/^$/d' | tail -n1)"
latest_stable="$(sort -V <<<"$stable_tags" | sed '/^$/d' | tail -n1)"

base="$(sed -E 's/^v([0-9]+\.[0-9]+\.[0-9]+).*/\1/' <<<"$tags" | sed '/^$/d' | sort -V | tail -n1)"
base="${base:-0.0.0}"
IFS=. read -r major minor patch <<<"$base"

if [[ "$mode" == stable ]]; then
  patch=$((patch + 1))
  point=0
  version="$major.$minor.$patch"
  previous="$latest_stable"
else
  escaped="${base//./\\.}"
  last_point="$(grep -E "^v${escaped}\.[0-9]+$" <<<"$tags" | sed -E 's/.*\.([0-9]+)$/\1/' | sort -n | tail -n1 || true)"
  point=$(( ${last_point:-0} + 1 ))
  version="$base.$point"
  previous="$latest_any"
fi

# Android versionCode must grow monotonically across both channels:
# 0.0.3.2 -> 3002, 0.0.4 -> 4000, 0.0.4.1 -> 4001. Limits: minor/patch < 100, point < 1000.
if (( minor >= 100 || patch >= 100 || point >= 1000 )); then
  echo "Version $version exceeds the versionCode scheme limits" >&2
  exit 1
fi
version_code=$(( major * 10000000 + minor * 100000 + patch * 1000 + point ))

echo "version=$version"
echo "tag=v$version"
echo "previous_tag=$previous"
echo "version_code=$version_code"
echo "marketing_version=$major.$minor.$patch"
