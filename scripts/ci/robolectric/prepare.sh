#!/usr/bin/env bash
set -euo pipefail

# Robolectric 4.14.1 runs the tests on API 34 and loads API 35 for resources.
# Keep both versions in sync with @Config, compileSdk and the Robolectric version.
manifest="$(dirname "$0")/sdks.sha512"
dir="${1:?expected a directory for the Robolectric SDK jars}"
mkdir -p "$dir"

verify() {
  [[ -f "$2" ]] && printf '%s  %s\n' "$1" "$2" | sha512sum --check --status
}

while read -r hash jar; do
  if verify "$hash" "$dir/$jar"; then
    echo "Verified cached $jar"
    continue
  fi
  version="${jar#android-all-instrumented-}"
  path="org/robolectric/android-all-instrumented/${version%.jar}/$jar"
  tmp="$(mktemp "$dir/.sdk.XXXXXXXX")"
  trap 'rm -f -- "$tmp"' EXIT
  for repo in https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2; do
    echo "Fetching $jar from $repo"
    if curl --fail --silent --show-error --location --proto '=https' \
        --connect-timeout 15 --max-time 180 --retry 2 --retry-delay 3 \
        --output "$tmp" "$repo/$path" && verify "$hash" "$tmp"; then
      mv -f -- "$tmp" "$dir/$jar"
      trap - EXIT
      break
    fi
    echo "Download or SHA-512 verification failed for $repo/$path" >&2
  done
  verify "$hash" "$dir/$jar" || { echo "No verified copy of $jar" >&2; exit 1; }
done < "$manifest"
