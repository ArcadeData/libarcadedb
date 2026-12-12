#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests scripts/check-glibc.sh with stand-in libraries and a stand-in objdump.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/bin" "$TMP/lib"
touch "$TMP/lib/libarcadedb.so" "$TMP/lib/libarcadedb_core.so"
# prints one symbol line for each version in $VERSIONS
cat > "$TMP/bin/objdump" << 'OBJ'
#!/usr/bin/env bash
for v in $VERSIONS; do echo "0000 DF *UND* 0000 (GLIBC_$v) memcpy"; done
OBJ
chmod +x "$TMP/bin/objdump"

# check VERSIONS: sets out and rc
check() { out=$(VERSIONS=$1 PATH="$TMP/bin:$PATH" bash "$ROOT/scripts/check-glibc.sh" "$TMP/lib" 2.35 2>&1); rc=$?; }

check "2.2.5 2.35 2.17"
[ "$rc" -eq 0 ] && grep -qF 2.35 <<< "$out" && pass accepts_2_35 || fail accepts_2_35 "exit $rc: $out"
check "2.17 2.38"
[ "$rc" -eq 1 ] && grep -qF 2.38 <<< "$out" && pass rejects_2_38 || fail rejects_2_38 "exit $rc: $out"
check "2.4 2.17"
[ "$rc" -eq 0 ] && grep -qF 2.17 <<< "$out" && pass compares_numerically || fail compares_numerically "exit $rc: $out"
check ""
[ "$rc" -eq 1 ] && grep -qF "no GLIBC_" <<< "$out" && pass rejects_no_symbols || fail rejects_no_symbols "exit $rc: $out"
finish
