#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests scripts/set-version.sh on a copy of pom.xml, with nightly.yml beside it to show it is left alone (needs mvn).
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/.github/workflows"
cp "$ROOT/pom.xml" "$TMP/pom.xml"
cp "$ROOT/.github/workflows/nightly.yml" "$TMP/.github/workflows/nightly.yml"

if bash "$ROOT/scripts/set-version.sh" 26.12.1 "$TMP"; then pass runs; else fail runs "exit $?"; fi

ev() { mvn -q -f "$TMP/pom.xml" help:evaluate -Dexpression="$1" -DforceStdout 2> /dev/null; }
[ "$(ev project.version)" = 26.12.1 ] && pass project_version || fail project_version "$(ev project.version)"
[ "$(ev arcadedb.version)" = 26.12.1 ] && pass engine_property || fail engine_property "$(ev arcadedb.version)"
# workflow files stay untouched: the default workflow token cannot push changes to them
diff -q "$ROOT/.github/workflows/nightly.yml" "$TMP/.github/workflows/nightly.yml" > /dev/null \
  && pass nightly_untouched || fail nightly_untouched "nightly.yml changed"

# only the two version lines change
changed=$(diff "$ROOT/pom.xml" "$TMP/pom.xml" | grep -c '^>')
[ "$changed" -eq 2 ] && pass only_two_lines || fail only_two_lines "$changed lines changed"

cp "$TMP/pom.xml" "$TMP/pom.first"; cp "$TMP/.github/workflows/nightly.yml" "$TMP/nightly.first"
bash "$ROOT/scripts/set-version.sh" 26.12.1 "$TMP"
diff -q "$TMP/pom.first" "$TMP/pom.xml" > /dev/null && diff -q "$TMP/nightly.first" "$TMP/.github/workflows/nightly.yml" > /dev/null \
  && pass idempotent || fail idempotent "second run changed the files"
ls "$TMP"/*.bak "$TMP"/.github/workflows/*.bak > /dev/null 2>&1 && fail no_backups "left .bak files" || pass no_backups
finish
