#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Checks that a release directory holds exactly the release assets (before SHA256SUMS is written): the platform archives
# and the SBOM. Anything else (a build log from an earlier attempt, say) would otherwise be published with the release.
#
# Usage: scripts/check-dist.sh VERSION DIR
set -euo pipefail
version=${1:?usage: check-dist.sh VERSION DIR}
dir=${2:?usage: check-dist.sh VERSION DIR}
expected=("libarcadedb-$version-linux-x86_64.tar.gz" "libarcadedb-$version-linux-aarch64.tar.gz" "libarcadedb-$version-macos-arm64.tar.gz" "libarcadedb-$version-windows-x86_64.zip" "libarcadedb-$version.cdx.json")
bad=0
for f in "${expected[@]}"; do
  [ -f "$dir/$f" ] || { echo "check-dist: missing $f" >&2; bad=1; }
done
for path in "$dir"/* "$dir"/.[!.]*; do
  [ -e "$path" ] || continue
  f=${path##*/}
  case " ${expected[*]} " in *" $f "*) ;; *) echo "check-dist: unexpected $f" >&2; bad=1 ;; esac
done
exit "$bad"
