#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests that the Go and Rust demo runners can use the libraries of an unpacked release. Runs copies of the scripts in a
# temporary root with a stand-in uname, go and cargo that record what they are given.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
TMP=$(cd "$TMP" && pwd -P)
mkdir -p "$TMP/bin" "$TMP/root/examples/go" "$TMP/root/examples/rust" "$TMP/root/scripts" "$TMP/release/lib" "$TMP/release/bin"
cp "$ROOT/examples/go/run.sh" "$TMP/root/examples/go/"
cp "$ROOT/examples/rust/run.sh" "$TMP/root/examples/rust/"
printf '#!/bin/sh\n' > "$TMP/root/scripts/check-rust-ffi.sh"
touch "$TMP/release/bin/libarcadedb.dll"
printf '#!/bin/sh\necho "$SYSTEM"\n' > "$TMP/bin/uname"
printf '#!/bin/sh\necho "CGO=$CGO_LDFLAGS"\necho "PATH=$PATH"\n' > "$TMP/bin/go"
printf '#!/bin/sh\necho "DIR=$ARCADEDB_LIB_DIR"\necho "PATH=$PATH"\n' > "$TMP/bin/cargo"
chmod +x "$TMP/bin/uname" "$TMP/bin/go" "$TMP/bin/cargo" "$TMP/root/scripts/check-rust-ffi.sh"

# run SYSTEM LANGUAGE: the runner of LANGUAGE against the release's lib/, given relative to the current directory
run() { (cd "$TMP/release" && PATH="$TMP/bin:$PATH" SYSTEM=$1 bash "$TMP/root/examples/$2/run.sh" lib 2>&1); }

out=$(run Linux go)
grep -qF "CGO=-L$TMP/release/lib -Wl,-rpath,$TMP/release/lib" <<< "$out" && pass go_uses_libdir || fail go_uses_libdir "$out"
out=$(run Linux rust)
grep -qF "DIR=$TMP/release/lib" <<< "$out" && pass rust_uses_libdir || fail rust_uses_libdir "$out"
# a Windows release keeps the DLLs beside lib/, in bin/: MinGW links them and both demos load them from there
out=$(run MINGW64_NT-10.0 go)
grep -qF "CGO=-L$TMP/release/bin" <<< "$out" && grep -qF "PATH=$TMP/release/bin:" <<< "$out" && pass go_windows_uses_bin || fail go_windows_uses_bin "$out"
out=$(run MINGW64_NT-10.0 rust)
grep -qF "DIR=$TMP/release/lib" <<< "$out" && grep -qF "PATH=$TMP/release/bin:" <<< "$out" && pass rust_windows_uses_bin || fail rust_windows_uses_bin "$out"
finish
