#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Runs the Go demo's tests, then the demo, against the built library.
# Usage: examples/go/run.sh   (needs target/lib: run scripts/build-native.sh first)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
LIBDIR=$ROOT/target/lib
[ -d "$LIBDIR" ] || {
  echo "library directory $LIBDIR not found: run scripts/build-native.sh first" >&2
  exit 1
}
case "$(uname -s)" in
  Darwin) export DYLD_LIBRARY_PATH="$LIBDIR${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}" ;;
  MINGW* | MSYS*) export PATH="$LIBDIR:$PATH" ;;
  *) export LD_LIBRARY_PATH="$LIBDIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" ;;
esac
cd "$ROOT/examples/go"
go test ./...
go run .
