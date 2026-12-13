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
case "$(uname -s)" in
  MINGW* | MSYS*)
    MSYS2_ARG_CONV_EXCL='*' cl -nologo -std:c11 -MD -W3 -WX -D_CRT_SECURE_NO_WARNINGS -I"$(cygpath -m "$ROOT/include")" \
      -I"$(cygpath -m "$ROOT/examples/c")" "$(cygpath -m "$ROOT/tests/c/smoke.c")" -Fo"$(cygpath -m "$OUT/smoke.obj")" \
      -Fe"$(cygpath -m "$OUT/smoke.exe")" -link "$(cygpath -m "$LIBDIR/libarcadedb.lib")"
    export PATH="$LIBDIR:$PATH"
    ;;
  *)
    cc -std=c11 -Wall -Werror -I"$ROOT/include" -I"$ROOT/examples/c" "$ROOT/tests/c/smoke.c" -L"$LIBDIR" -larcadedb -pthread \
      -o "$OUT/smoke"
    case "$(uname -s)" in
      Darwin) export DYLD_LIBRARY_PATH="$LIBDIR${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}" ;;
      *) export LD_LIBRARY_PATH="$LIBDIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" ;;
    esac
    ;;
esac
cd "$OUT"
"$OUT/smoke"
