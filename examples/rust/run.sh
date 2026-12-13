#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Builds and runs the Rust demo against the built library (target/lib: run scripts/build-native.sh first).
# build.rs embeds an rpath to target/lib, so no DYLD_LIBRARY_PATH / LD_LIBRARY_PATH is needed.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
[ -d "$ROOT/target/lib" ] || {
  echo "library directory $ROOT/target/lib not found: run scripts/build-native.sh first" >&2
  exit 1
}
"$ROOT/scripts/check-rust-ffi.sh"
case "$(uname -s)" in
  MINGW* | MSYS*) export PATH="$ROOT/target/lib:$PATH" ;;
esac
cd "$ROOT/examples/rust"
cargo run --release
