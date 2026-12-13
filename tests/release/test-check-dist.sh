#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Tests scripts/check-dist.sh: the release directory holds exactly the expected assets.
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
V=26.12.1
mk() { local d=$TMP/$1; mkdir -p "$d"; shift; for f in "$@"; do touch "$d/$f"; done; echo "$d"; }
ALL=("libarcadedb-$V-linux-x86_64.tar.gz" "libarcadedb-$V-macos-arm64.tar.gz" "libarcadedb-$V.cdx.json" "libarcadedb-$V-linux-aarch64.tar.gz" "libarcadedb-$V-windows-x86_64.zip")

bash "$ROOT/scripts/check-dist.sh" "$V" "$(mk good "${ALL[@]}")" > /dev/null 2>&1 && pass exact_set || fail exact_set "rejected the expected assets"
err=$(bash "$ROOT/scripts/check-dist.sh" "$V" "$(mk extra "${ALL[@]}" build.log)" 2>&1); rc=$?
[ "$rc" -ne 0 ] && grep -qF "unexpected build.log" <<< "$err" && pass rejects_extra || fail rejects_extra "exit $rc: $err"
err=$(bash "$ROOT/scripts/check-dist.sh" "$V" "$(mk missing "${ALL[0]}" "${ALL[2]}")" 2>&1); rc=$?
[ "$rc" -ne 0 ] && grep -qF "missing libarcadedb-$V-macos-arm64.tar.gz" <<< "$err" && pass rejects_missing || fail rejects_missing "exit $rc: $err"
err=$(bash "$ROOT/scripts/check-dist.sh" "$V" "$(mk missing_arm64 "${ALL[@]:0:3}")" 2>&1); rc=$?
[ "$rc" -ne 0 ] && grep -qF "missing libarcadedb-$V-linux-aarch64.tar.gz" <<< "$err" && pass rejects_missing_arm64 || fail rejects_missing_arm64 "exit $rc: $err"
err=$(bash "$ROOT/scripts/check-dist.sh" "$V" "$(mk missing_windows "${ALL[@]:0:4}")" 2>&1); rc=$?
[ "$rc" -ne 0 ] && grep -qF "missing libarcadedb-$V-windows-x86_64.zip" <<< "$err" && pass rejects_missing_windows || fail rejects_missing_windows "exit $rc: $err"
finish
