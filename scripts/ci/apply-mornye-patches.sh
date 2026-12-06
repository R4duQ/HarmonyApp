#!/usr/bin/env bash
set -euo pipefail

# Applies Harmony's changes to the Mornye runtime before it is built:
#
#   apply-mornye-patches.sh <Mornye checkout> <commit it is at>
#
# The patches for a Mornye commit live in scripts/ci/mornye-patches/<commit>/
# and apply in name order. A commit with no folder is built as it is. A patch
# that does not apply stops the build: it was written for that exact source.
# Being LGPL-3.0 code, the changes are published here under the same terms.

SOURCE_DIR="${1:?Mornye checkout}"
COMMIT="${2:?Mornye commit}"
PATCH_DIR="$(cd "$(dirname "$0")" && pwd)/mornye-patches/$COMMIT"

if [[ ! -d "$PATCH_DIR" ]]; then
  echo "Mornye $COMMIT: no Harmony patches"
  exit 0
fi
shopt -s nullglob
PATCHES=("$PATCH_DIR"/*.patch)
for PATCH in "${PATCHES[@]}"; do
  if ! git -C "$SOURCE_DIR" apply --check "$PATCH"; then
    echo "ERROR: $(basename "$PATCH") does not apply to Mornye $COMMIT" >&2
    exit 19
  fi
  git -C "$SOURCE_DIR" apply "$PATCH"
  echo "Mornye $COMMIT: applied $(basename "$PATCH")"
done
