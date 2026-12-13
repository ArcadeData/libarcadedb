#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Builds and runs the Rust demo against the built library.
# Usage: examples/rust/run.sh [LIBDIR]   (default target/lib; the lib/ directory of an unpacked release works too)
# Outside Windows build.rs embeds an rpath to LIBDIR, so no DYLD_LIBRARY_PATH / LD_LIBRARY_PATH is needed.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
LIBDIR=$(cd "${1:-$ROOT/target/lib}" 2> /dev/null && pwd) || {
  echo "library directory ${1:-$ROOT/target/lib} not found: run scripts/build-native.sh first" >&2
  exit 1
}
"$ROOT/scripts/check-rust-ffi.sh"
export ARCADEDB_LIB_DIR=$LIBDIR
case "$(uname -s)" in
  MINGW* | MSYS*)
    # a release has the DLLs in bin/, beside lib/
    DLLDIR=$LIBDIR
    if [ -f "$LIBDIR/../bin/libarcadedb.dll" ]; then DLLDIR=$(cd "$LIBDIR/../bin" && pwd); fi
    export PATH="$DLLDIR:$PATH"
    # build.rs hands this to link.exe, which needs a D:/... path
    ARCADEDB_LIB_DIR=$(cygpath -m "$LIBDIR" 2> /dev/null || echo "$LIBDIR")
    ;;
esac
cd "$ROOT/examples/rust"
cargo run --release
