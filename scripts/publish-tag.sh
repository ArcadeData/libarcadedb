#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Commits the release version on top of the checked-out commit, tags it, and pushes the commit to main and the tag in one
# atomic push: if main moved since the build, both are rejected and nothing is left behind.
# Resumable: if the tag is already on the remote (an earlier attempt pushed, then failed to create the release), it checks
# that the tagged pom carries VERSION and exits 0 without pushing again.
#
# Usage: scripts/publish-tag.sh VERSION [REMOTE]   (REMOTE defaults to origin; git user.name/email must be set)
set -euo pipefail
version=${1:?usage: publish-tag.sh VERSION [REMOTE]}
remote=${2:-origin}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

if git ls-remote --exit-code --tags "$remote" "refs/tags/$version" > /dev/null 2>&1; then
  git fetch -q "$remote" "refs/tags/$version:refs/tags/$version"
  if ! grep -qF "<arcadedb.version>$version</arcadedb.version>" <<< "$(git show "$version:pom.xml")"; then
    echo "publish-tag: tag $version exists on $remote but its pom.xml is not at $version" >&2
    exit 1
  fi
  echo "publish-tag: tag $version already pushed to $remote, resuming"
  exit 0
fi

scripts/set-version.sh "$version"
git add pom.xml
git diff --cached --quiet || git commit -q -m "release: $version"
git tag -a "$version" -m "libarcadedb $version"
git push --atomic "$remote" "HEAD:refs/heads/main" "refs/tags/$version"
