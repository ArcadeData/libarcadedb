#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Tests the CycloneDX SBOM the Maven build writes (needs mvn and jq; runs mvn package without tests).
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
cd "$ROOT" || exit 1
LOG=$(mktemp)
trap 'rm -f "$LOG"' EXIT
mvn -B -q -DskipTests package > "$LOG" 2>&1 || { tail -30 "$LOG"; fail build "mvn package failed"; finish; }
ev() { mvn -q help:evaluate -Dexpression="$1" -DforceStdout 2> /dev/null; }
V=$(ev project.version); E=$(ev arcadedb.version)
SBOM=target/libarcadedb-$V.cdx.json
[ -f "$SBOM" ] || { fail exists "no $SBOM"; finish; }
pass exists

q() { jq -r "$1" "$SBOM"; }
[ "$(q .bomFormat)" = CycloneDX ] && pass format || fail format "$(q .bomFormat)"
[ "$(q .metadata.component.name)" = libarcadedb ] && pass meta_name || fail meta_name "$(q .metadata.component.name)"
[ "$(q .metadata.component.version)" = "$V" ] && pass meta_version || fail meta_version "$(q .metadata.component.version)"
[ "$(q '[.metadata.component.licenses[]?.license.id] | join(",")')" = Apache-2.0 ] && pass meta_license \
  || fail meta_license "$(q '.metadata.component.licenses')"
[ "$(q "[.components[] | select(.name == \"arcadedb-engine\") | .version] | join(\",\")")" = "$E" ] && pass engine \
  || fail engine "arcadedb-engine $E not listed"
[ "$(q "[.components[] | select(.name == \"arcadedb-integration\") | .version] | join(\",\")")" = "$E" ] && pass integration \
  || fail integration "arcadedb-integration $E not listed"
# the GraalVM SDK (nativeimage, word) is listed: arcadedb-engine depends on graal-sdk at compile scope, and the image holds it
for leak in junit-jupiter assertj-core; do
  [ "$(q "[.components[] | select(.name == \"$leak\")] | length")" = 0 ] && pass "no_$leak" || fail "no_$leak" "$leak is listed"
done
finish
