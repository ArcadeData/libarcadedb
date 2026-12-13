#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests scripts/gen-def.sh, the export list of the Windows shim DLL.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

def=$(bash "$ROOT/scripts/gen-def.sh" "$ROOT/include/arcadedb.h" 2>&1)
[ "$(head -2 <<< "$def")" = $'LIBRARY libarcadedb\nEXPORTS' ] && pass starts_with_library || fail starts_with_library "$(head -2 <<< "$def")"
count=$(grep -c '^arcadedb_[a-z_]*$' <<< "$def")
[ "$count" -ge 50 ] && grep -qx arcadedb_abi_version <<< "$def" && pass lists_every_function || fail lists_every_function "$count names"

printf '/* arcadedb_ghost() is prose */\nint arcadedb_real(void);\n' > "$TMP/fixture.h"
got=$(bash "$ROOT/scripts/gen-def.sh" "$TMP/fixture.h" 2>&1)
[ "$got" = $'LIBRARY libarcadedb\nEXPORTS\narcadedb_real' ] && pass ignores_comments || fail ignores_comments "$got"
finish
