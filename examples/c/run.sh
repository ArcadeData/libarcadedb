#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Builds and runs the C demo against the built library.
# Usage: examples/c/run.sh [LIBDIR]   (default target/lib)
# LEAK_CHECK=1 runs it under valgrind (Linux) or leaks (macOS) and fails on a definite leak.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
LIBDIR=$(cd "${1:-$ROOT/target/lib}" 2> /dev/null && pwd) || {
  echo "library directory ${1:-$ROOT/target/lib} not found: run scripts/build-native.sh first" >&2
  exit 1
}
OUT=$ROOT/target/c-demo
mkdir -p "$OUT"
cc -std=c11 -Wall -Werror -I"$ROOT/include" "$ROOT/examples/c/demo.c" -L"$LIBDIR" -larcadedb -pthread -Wl,-rpath,"$LIBDIR" -o "$OUT/demo"
case "$(uname -s)" in
  Darwin) export DYLD_LIBRARY_PATH="$LIBDIR${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}" ;;
  *) export LD_LIBRARY_PATH="$LIBDIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" ;;
esac
cd "$OUT"
if [ "${LEAK_CHECK:-0}" = 1 ]; then
  case "$(uname -s)" in
    Darwin) MallocStackLogging=1 leaks --atExit -- "$OUT/demo" ;;
    *) valgrind --leak-check=full --errors-for-leak-kinds=definite --error-exitcode=1 "$OUT/demo" ;;
  esac
else
  "$OUT/demo"
fi
