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
      MallocStackLogging=1 leaks --atExit -- "$OUT/demo" 2>&1 | tee "$OUT/leaks.out"
      if grep -q "not debuggable" "$OUT/leaks.out"; then
        echo "leaks could not scan the whole process (not debuggable)" >&2
        exit 1
      fi
      grep -q "0 leaks for 0 total leaked bytes" "$OUT/leaks.out" ;;
    *)
      # valgrind exits with the demo's own status unless it finds an error, then with --error-exitcode: set -e fails on both.
      # 99, not 1, so the log tells a valgrind finding from a demo failure.
      valgrind --leak-check=full --errors-for-leak-kinds=definite --error-exitcode=99 "$OUT/demo" ;;
  esac
else
  "$OUT/demo"
fi
