#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Prints the module definition file of the Windows shim DLL: it exports every function the header declares. A Windows DLL
# exports nothing by default, and the header carries no __declspec(dllexport).
#
# Usage: scripts/gen-def.sh HEADER
set -euo pipefail
header=${1:?usage: gen-def.sh HEADER}
echo "LIBRARY libarcadedb"
echo "EXPORTS"
# declarations only: comments are stripped first, so a function named in prose does not count
perl -0pe 's{/\*.*?\*/}{}gs' "$header" | grep -o -E 'arcadedb_[a-z_]*\(' | tr -d '(' | sort -u
