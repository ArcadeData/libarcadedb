#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests that the build names one GraalVM release: the one setup-graalvm downloads.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
want=$(sed -n 's|.*releases/download/graal-\([0-9.]*\)$|\1|p' "$ROOT/.github/actions/setup-graalvm/action.yml")
[ -n "$want" ] && pass found_download_version || fail found_download_version "no graal-<version> URL in setup-graalvm"

got=$(sed -n 's|.*<graalvm.sdk.version>\(.*\)</graalvm.sdk.version>.*|\1|p' "$ROOT/pom.xml")
[ "$got" = "$want" ] && pass pom_sdk || fail pom_sdk "pom.xml has $got, setup-graalvm downloads $want"

for f in scripts/build-native.sh README.md examples/README.md; do
  named=$(grep -o -E '(GraalVM( CE)? |graalvm-ce-)[0-9]+(\.[0-9]+)+' "$ROOT/$f" | grep -o -E '[0-9]+(\.[0-9]+)+$' | sort -u)
  [ "$named" = "$want" ] && pass "names_$f" || fail "names_$f" "names '$named', expected $want"
done
finish
