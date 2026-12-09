#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Resolves and validates the version of a libarcadedb release, which is the version of the ArcadeDB engine it is built on.
#
# Usage: scripts/release-check.sh [VERSION]   (no VERSION: the latest upstream release)
# Prints the version on stdout and exits 0 when:
#   - UPSTREAM_REPO has a published, non-prerelease release tagged VERSION,
#   - com.arcadedb:arcadedb-engine:VERSION is on Maven Central,
#   - SELF_REPO has no tag and no release named VERSION.
# Otherwise prints the reason on stderr and exits 1. Needs gh, authenticated (GH_TOKEN in CI).
set -euo pipefail
UPSTREAM_REPO=${UPSTREAM_REPO:-ArcadeData/arcadedb}
SELF_REPO=${SELF_REPO:-ArcadeData/libarcadedb}
CENTRAL_BASE=${CENTRAL_BASE:-https://repo1.maven.org/maven2}

die() { echo "release-check: $*" >&2; exit 1; }

version=${1:-}
if [ -z "$version" ]; then
  version=$(gh api "repos/$UPSTREAM_REPO/releases/latest" --jq .tag_name 2> /dev/null) \
    || die "cannot read the latest release of $UPSTREAM_REPO"
fi

flags=$(gh api "repos/$UPSTREAM_REPO/releases/tags/$version" --jq '"\(.draft) \(.prerelease)"' 2> /dev/null) \
  || die "no release $version in $UPSTREAM_REPO"
[ "$flags" = "false false" ] || die "$UPSTREAM_REPO release $version is a draft or a prerelease"

pom="$CENTRAL_BASE/com/arcadedb/arcadedb-engine/$version/arcadedb-engine-$version.pom"
curl -sfI --retry 3 --max-time 30 "$pom" > /dev/null \
  || die "arcadedb-engine $version is not on Maven Central yet, retry later ($pom)"

if gh api "repos/$SELF_REPO/git/ref/tags/$version" > /dev/null 2>&1 \
  || gh api "repos/$SELF_REPO/releases/tags/$version" > /dev/null 2>&1; then
  die "$version is already released in $SELF_REPO"
fi

echo "$version"
