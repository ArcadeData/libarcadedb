#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Compiles tests/c/smoke.c against include/arcadedb.h and the built library, then runs it.
# Usage: scripts/run-c-smoke.sh [LIBDIR]   (default target/lib)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
LIBDIR=$(cd "${1:-$ROOT/target/lib}" 2> /dev/null && pwd) || {
  echo "library directory ${1:-$ROOT/target/lib} not found: run scripts/build-native.sh first" >&2
  exit 1
}
OUT=$ROOT/target/c-smoke
mkdir -p "$OUT"
cc -std=c11 -Wall -Werror -I"$ROOT/include" "$ROOT/tests/c/smoke.c" -L"$LIBDIR" -larcadedb -pthread -o "$OUT/smoke"
case "$(uname -s)" in
  Darwin) export DYLD_LIBRARY_PATH="$LIBDIR${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}" ;;
  *) export LD_LIBRARY_PATH="$LIBDIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" ;;
esac
cd "$OUT"
"$OUT/smoke"
