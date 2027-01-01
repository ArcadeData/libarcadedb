#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests scripts/package-release.sh with stand-in library files.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
case "$(uname -sm)" in
  "Linux x86_64") EXT=so; PLATFORM=linux-x86_64 ;;
  "Linux aarch64") EXT=so; PLATFORM=linux-aarch64 ;;
  "Darwin arm64") EXT=dylib; PLATFORM=macos-arm64 ;;
  *) echo "unsupported test host $(uname -sm)"; exit 1 ;;
esac
V=0.0.0-test
D=libarcadedb-$V-$PLATFORM
mkdir -p "$TMP/lib" "$TMP/out"
touch "$TMP/lib/libarcadedb.$EXT" "$TMP/lib/libarcadedb_core.$EXT"
echo '{}' > "$TMP/libarcadedb-$V.cdx.json"

out=$(bash "$ROOT/scripts/package-release.sh" "$V" "$TMP/lib" "$TMP/libarcadedb-$V.cdx.json" "$TMP/out")
[ "$out" = "$TMP/out/$D.tar.gz" ] && pass prints_path || fail prints_path "printed '$out'"
want=$(printf '%s\n' "$D/" "$D/LICENSE" "$D/NOTICE" "$D/include/" "$D/include/arcadedb.h" "$D/lib/" \
  "$D/lib/libarcadedb.$EXT" "$D/lib/libarcadedb_core.$EXT" "$D/libarcadedb-$V.cdx.json" | sort)
got=$(tar tzf "$TMP/out/$D.tar.gz" 2> /dev/null | sort)
[ "$got" = "$want" ] && pass contents || fail contents "$(diff <(echo "$want") <(echo "$got"))"

# the arm64 name, from any test host: a stand-in uname
mkdir -p "$TMP/bin" "$TMP/armlib"
printf '#!/bin/sh\necho "Linux aarch64"\n' > "$TMP/bin/uname"; chmod +x "$TMP/bin/uname"
touch "$TMP/armlib/libarcadedb.so" "$TMP/armlib/libarcadedb_core.so"
out=$(PATH="$TMP/bin:$PATH" bash "$ROOT/scripts/package-release.sh" "$V" "$TMP/armlib" "$TMP/libarcadedb-$V.cdx.json" "$TMP/arm" 2>&1)
[ "$out" = "$TMP/arm/libarcadedb-$V-linux-aarch64.tar.gz" ] && pass arm64_name || fail arm64_name "printed '$out'"

# the Windows zip, from any test host: DLLs in bin/, the shim's import library in lib/
printf '#!/bin/sh\necho "MINGW64_NT-10.0-26100 x86_64"\n' > "$TMP/bin/uname"
mkdir -p "$TMP/winlib"
touch "$TMP/winlib/libarcadedb.dll" "$TMP/winlib/libarcadedb_core.dll" "$TMP/winlib/libarcadedb.lib" "$TMP/winlib/libarcadedb_core.lib"
W=libarcadedb-$V-windows-x86_64
out=$(PATH="$TMP/bin:$PATH" bash "$ROOT/scripts/package-release.sh" "$V" "$TMP/winlib" "$TMP/libarcadedb-$V.cdx.json" "$TMP/win" 2>&1)
[ "$out" = "$TMP/win/$W.zip" ] && pass windows_name || fail windows_name "printed '$out'"
want=$(printf '%s\n' "$W/LICENSE" "$W/NOTICE" "$W/bin/libarcadedb.dll" "$W/bin/libarcadedb_core.dll" "$W/include/arcadedb.h" \
  "$W/lib/libarcadedb.lib" "$W/libarcadedb-$V.cdx.json" | sort)
got=$(unzip -Z1 "$TMP/win/$W.zip" 2> /dev/null | grep -v '/$' | sort)
[ "$got" = "$want" ] && pass windows_layout || fail windows_layout "$(diff <(echo "$want") <(echo "$got"))"

printf 'x\0arcadedb__raw_coverage_dump\0x' > "$TMP/lib/libarcadedb_core.$EXT"
err=$(bash "$ROOT/scripts/package-release.sh" "$V" "$TMP/lib" "$TMP/libarcadedb-$V.cdx.json" "$TMP/out1" 2>&1 > /dev/null); rc=$?
[ "$rc" -eq 1 ] && grep -qF "COVERAGE=1 build" <<< "$err" && [ ! -e "$TMP/out1" ] && pass rejects_coverage_build || fail rejects_coverage_build "exit $rc: $err"

rm "$TMP/lib/libarcadedb_core.$EXT"
err=$(bash "$ROOT/scripts/package-release.sh" "$V" "$TMP/lib" "$TMP/libarcadedb-$V.cdx.json" "$TMP/out2" 2>&1 > /dev/null); rc=$?
[ "$rc" -eq 1 ] && grep -qF "missing libarcadedb_core" <<< "$err" && pass missing_core || fail missing_core "exit $rc: $err"
finish
