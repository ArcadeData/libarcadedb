#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Fails unless the arcadedb_* functions declared in examples/rust/src/ffi.rs are exactly those include/arcadedb.h declares.
# Usage: scripts/check-rust-ffi.sh   (plain bash, grep, sed and perl: no Rust needed)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
HEADER=$ROOT/include/arcadedb.h
FFI=$ROOT/examples/rust/src/ffi.rs

# declarations only: comments are stripped first, so a function named in prose does not count
DECLARED=$(perl -0pe 's{/\*.*?\*/}{}gs' "$HEADER" | grep -o -E 'arcadedb_[a-z_]*\(' | tr -d '(' | sort -u)
COUNT=$(printf '%s\n' "$DECLARED" | grep -c . || true)
if [ "$COUNT" -lt 50 ]; then
  echo "found only $COUNT function declarations in $HEADER: the extraction no longer reaches the header's API" >&2
  exit 1
fi

# Rust side: `fn arcadedb_name(` inside the extern block, line comments stripped
RUST=$(sed 's://.*$::' "$FFI" | grep -o -E 'fn arcadedb_[a-z_]*\(' | sed -e 's/^fn //' -e 's/($//' | sort -u || true)

MISSING=$(comm -23 <(printf '%s\n' "$DECLARED") <(printf '%s\n' "$RUST"))
EXTRA=$(comm -13 <(printf '%s\n' "$DECLARED") <(printf '%s\n' "$RUST"))
if [ -n "$MISSING" ] || [ -n "$EXTRA" ]; then
  if [ -n "$MISSING" ]; then
    echo "declared in include/arcadedb.h but missing from examples/rust/src/ffi.rs:" >&2
    printf '  %s\n' $MISSING >&2
  fi
  if [ -n "$EXTRA" ]; then
    echo "declared in examples/rust/src/ffi.rs but not in include/arcadedb.h:" >&2
    printf '  %s\n' $EXTRA >&2
  fi
  exit 1
fi
echo "examples/rust/src/ffi.rs declares exactly the $COUNT functions of include/arcadedb.h"
