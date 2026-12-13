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
case "$(uname -s)" in
  MINGW* | MSYS*)
    MSYS2_ARG_CONV_EXCL='*' cl -nologo -std:c11 -MD -W3 -WX -D_CRT_SECURE_NO_WARNINGS -I"$(cygpath -m "$ROOT/include")" \
      "$(cygpath -m "$ROOT/examples/c/demo.c")" -Fo"$(cygpath -m "$OUT/demo.obj")" -Fe"$(cygpath -m "$OUT/demo.exe")" \
      -link "$(cygpath -m "$LIBDIR/libarcadedb.lib")"
    if [ "${LEAK_CHECK:-0}" = 1 ]; then echo "no leak check on Windows: running the demo without one" >&2; fi
    cd "$OUT"
    # a release has the DLLs in bin/, beside lib/
    DLLDIR=$LIBDIR
    if [ -f "$LIBDIR/../bin/libarcadedb.dll" ]; then DLLDIR=$(cd "$LIBDIR/../bin" && pwd); fi
    PATH="$DLLDIR:$PATH" exec "$OUT/demo.exe"
    ;;
esac
cc -std=c11 -Wall -Werror -I"$ROOT/include" "$ROOT/examples/c/demo.c" -L"$LIBDIR" -larcadedb -pthread -Wl,-rpath,"$LIBDIR" -o "$OUT/demo"
case "$(uname -s)" in
  Darwin) export DYLD_LIBRARY_PATH="$LIBDIR${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}" ;;
  *) export LD_LIBRARY_PATH="$LIBDIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" ;;
esac
cd "$OUT"
if [ "${LEAK_CHECK:-0}" = 1 ]; then
  case "$(uname -s)" in
    Darwin)
      # leaks scans only read-only memory of a process without get-task-allow, so sign the demo with it.
      cat > "$OUT/entitlements.plist" << 'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict><key>com.apple.security.get-task-allow</key><true/></dict></plist>
PLIST
      codesign -s - -f --entitlements "$OUT/entitlements.plist" "$OUT/demo"
      # leaks exits 0 when it finds no leaks, whatever the demo's own exit status (leaks(1), EXIT STATUS), so the demo
      # runs once on its own first: a failing demo fails this script before the leak scan can report it clean.
      "$OUT/demo" > "$OUT/demo.out" 2>&1 || {
        cat "$OUT/demo.out"
        echo "the demo failed before the leak scan" >&2
        exit 1
      }
      # Into a file, not a pipe, and bounded: on a GitHub macOS runner leaks wrote its whole report and the demo it had
      # scanned then stayed alive, holding the pipe to tee open until the job timed out.
      MallocStackLogging=1 leaks --atExit -- "$OUT/demo" > "$OUT/leaks.out" 2>&1 &
      LEAKS_PID=$!
      for _ in $(seq 1 300); do
        kill -0 "$LEAKS_PID" 2> /dev/null || break
        sleep 1
      done
      if kill -0 "$LEAKS_PID" 2> /dev/null; then
        kill "$LEAKS_PID" 2> /dev/null || true
        pkill -f "$OUT/demo" || true
        cat "$OUT/leaks.out"
        echo "leaks did not finish within 300 seconds" >&2
        exit 1
      fi
      wait "$LEAKS_PID" || true # its status is read from the report below, which also covers a leak
      pkill -f "$OUT/demo" || true
      cat "$OUT/leaks.out"
      if grep -q "not debuggable" "$OUT/leaks.out"; then
        echo "leaks could not scan the whole process (not debuggable)" >&2
        exit 1
      fi
      grep -q "0 leaks for 0 total leaked bytes" "$OUT/leaks.out" ;;
    *)
      # On arm64 the GraalVM-compiled library writes just below the stack pointer. x86_64 has a 128-byte red zone there, arm64
      # has none, so memcheck reports thousands of errors that are not leaks: judge the leak summary alone. set -e still fails
      # on the demo's own exit status.
      if [ "$(uname -m)" = aarch64 ]; then
        valgrind --leak-check=full --show-leak-kinds=definite --undef-value-errors=no --log-file="$OUT/valgrind.log" "$OUT/demo"
        grep -E 'definitely lost|ERROR SUMMARY' "$OUT/valgrind.log" || true
        grep -q -E 'definitely lost: 0 bytes in 0 blocks|All heap blocks were freed' "$OUT/valgrind.log" || {
          cat "$OUT/valgrind.log"
          echo "valgrind found a definite leak" >&2
          exit 1
        }
        exit 0
      fi
      # valgrind exits with the demo's own status unless it finds an error, then with --error-exitcode: set -e fails on both.
      # 99, not 1, so the log tells a valgrind finding from a demo failure.
      valgrind --leak-check=full --errors-for-leak-kinds=definite --error-exitcode=99 "$OUT/demo" ;;
  esac
else
  "$OUT/demo"
fi
