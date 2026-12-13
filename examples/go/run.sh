#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Runs the Go demo's tests, then the demo, against the built library.
# Usage: examples/go/run.sh [LIBDIR]   (default target/lib; the lib/ directory of an unpacked release works too)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
LIBDIR=$(cd "${1:-$ROOT/target/lib}" 2> /dev/null && pwd) || {
  echo "library directory ${1:-$ROOT/target/lib} not found: run scripts/build-native.sh first" >&2
  exit 1
}
# CGO_LDFLAGS come before the flags in main.go, so LIBDIR wins over target/lib
case "$(uname -s)" in
  Darwin)
    export CGO_LDFLAGS="-L$LIBDIR -Wl,-rpath,$LIBDIR"
    export DYLD_LIBRARY_PATH="$LIBDIR${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}"
    ;;
  MINGW* | MSYS*)
    # a release has the DLLs in bin/, beside lib/; MinGW links a DLL directly
    DLLDIR=$LIBDIR
    if [ -f "$LIBDIR/../bin/libarcadedb.dll" ]; then DLLDIR=$(cd "$LIBDIR/../bin" && pwd); fi
    export CGO_LDFLAGS="-L$DLLDIR"
    export PATH="$DLLDIR:$PATH"
    ;;
  *)
    export CGO_LDFLAGS="-L$LIBDIR -Wl,-rpath,$LIBDIR"
    export LD_LIBRARY_PATH="$LIBDIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    ;;
esac
cd "$ROOT/examples/go"
go test ./...
go run .
