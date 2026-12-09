#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Tests scripts/publish-tag.sh against a local bare repository standing in for origin.
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid
V=26.12.1
q() { git "$@" > /dev/null 2>&1; }

# origin with main holding this repository's pom.xml and the scripts the publish step runs
q init --bare -b main "$TMP/origin.git"
q clone "$TMP/origin.git" "$TMP/seed"
mkdir -p "$TMP/seed/scripts"
cp "$ROOT/pom.xml" "$TMP/seed/"; cp "$ROOT/scripts/set-version.sh" "$ROOT/scripts/publish-tag.sh" "$TMP/seed/scripts/" 2> /dev/null
q -C "$TMP/seed" add -A; q -C "$TMP/seed" commit -m base; q -C "$TMP/seed" push origin HEAD:main
BASE=$(git -C "$TMP/seed" rev-parse HEAD)
checkout() { q clone "$TMP/origin.git" "$TMP/$1"; q -C "$TMP/$1" checkout --detach "$BASE"; cp "$ROOT/scripts/publish-tag.sh" "$ROOT/scripts/set-version.sh" "$TMP/$1/scripts/" 2> /dev/null; }
remote_tag() { git -C "$TMP/origin.git" rev-parse -q --verify "refs/tags/$V^{commit}" 2> /dev/null; }
remote_main() { git -C "$TMP/origin.git" rev-parse main; }

# fresh: commit + tag pushed together
checkout a
(cd "$TMP/a" && bash scripts/publish-tag.sh "$V") > /dev/null 2>&1; rc=$?
[ "$rc" -eq 0 ] && [ "$(remote_tag)" = "$(remote_main)" ] && [ "$(git -C "$TMP/origin.git" log -1 --format=%s main)" = "release: $V" ] \
  && pass fresh || fail fresh "exit $rc, tag $(remote_tag), main $(remote_main)"
RELEASED=$(remote_main)

# re-run after the push already happened (the release creation failed): resumes without a new commit
checkout b
out=$(cd "$TMP/b" && bash scripts/publish-tag.sh "$V" 2>&1); rc=$?
[ "$rc" -eq 0 ] && [ "$(remote_main)" = "$RELEASED" ] && grep -qF "already pushed" <<< "$out" && pass resumes || fail resumes "exit $rc: $out"

# main moved since the build: nothing is pushed, no tag
q -C "$TMP/origin.git" tag -d "$V"
q -C "$TMP/seed" fetch origin; q -C "$TMP/seed" reset --hard origin/main
echo moved > "$TMP/seed/moved.txt"; q -C "$TMP/seed" add -A; q -C "$TMP/seed" commit -m moved; q -C "$TMP/seed" push origin HEAD:main
MOVED=$(remote_main)
checkout c
(cd "$TMP/c" && bash scripts/publish-tag.sh "$V") > /dev/null 2>&1; rc=$?
[ "$rc" -ne 0 ] && [ -z "$(remote_tag)" ] && [ "$(remote_main)" = "$MOVED" ] && pass main_moved || fail main_moved "exit $rc, tag '$(remote_tag)'"
finish
