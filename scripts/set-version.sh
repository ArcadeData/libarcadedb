#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Sets the release version (the engine version) in a checkout:
#   pom.xml                        the project <version> and the <arcadedb.version> property
#   .github/workflows/nightly.yml  the released-engine entry of the engine matrix (the -SNAPSHOT entry is kept)
# Idempotent; needs no Maven.
#
# Usage: scripts/set-version.sh VERSION [ROOT]   (ROOT defaults to this repository)
set -euo pipefail
version=${1:?usage: set-version.sh VERSION [ROOT]}
ROOT=${2:-$(cd "$(dirname "$0")/.." && pwd)}
pom="$ROOT/pom.xml"
nightly="$ROOT/.github/workflows/nightly.yml"

# rewrite FILE with awk PROGRAM, failing unless the program reports exactly one change per expected marker
rewrite() {
  local file=$1 program=$2 tmp
  tmp=$(mktemp)
  if ! awk -v v="$version" "$program" "$file" > "$tmp"; then
    rm -f "$tmp"; echo "set-version: no match in $file" >&2; exit 1
  fi
  cat "$tmp" > "$file"; rm -f "$tmp"
}

# the project version is the first <version> in the pom (it precedes <dependencies>); the property is unique
rewrite "$pom" '
  !p && /^  <version>[^<]*<\/version>/ { sub(/<version>[^<]*</, "<version>" v "<"); p = 1 }
  /<arcadedb\.version>[^<]*<\/arcadedb\.version>/ { sub(/<arcadedb\.version>[^<]*</, "<arcadedb.version>" v "<"); a = 1 }
  { print }
  END { exit !(p && a) }'

rewrite "$nightly" '
  /^ *engine: \["[^"]*", "[^"]*-SNAPSHOT"\]/ { sub(/\["[^"]*"/, "[\"" v "\""); n = 1 }
  { print }
  END { exit !n }'
