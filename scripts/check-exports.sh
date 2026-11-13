#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Fails unless the built library exports, as a defined dynamic symbol, every function include/arcadedb.h declares.
# Usage: scripts/check-exports.sh [LIBDIR]   (default target/lib)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
LIBDIR=${1:-$ROOT/target/lib}
HEADER=$ROOT/include/arcadedb.h

case "$(uname -s)" in
  Darwin) LIB=$LIBDIR/libarcadedb.dylib ;;
  Linux) LIB=$LIBDIR/libarcadedb.so ;;
  *)
    echo "unsupported platform $(uname -s)" >&2
    exit 1
    ;;
esac
[ -f "$LIB" ] || {
  echo "$LIB not found: run scripts/build-native.sh first" >&2
  exit 1
}

# declarations only: comments are stripped first, so a function named in prose does not count
DECLARED=$(perl -0pe 's{/\*.*?\*/}{}gs' "$HEADER" | grep -o -E 'arcadedb_[a-z_]*\(' | tr -d '(' | sort -u)
COUNT=$(printf '%s\n' "$DECLARED" | grep -c . || true)
if [ "$COUNT" -lt 50 ]; then
  echo "found only $COUNT function declarations in $HEADER: the extraction no longer reaches the header's API" >&2
  exit 1
fi

case "$(uname -s)" in
  Darwin) EXPORTED=$(nm -gU "$LIB" | awk '{print $3}' | sed 's/^_//' | sort -u) ;;
  Linux) EXPORTED=$(nm -D --defined-only "$LIB" | awk '{print $3}' | sort -u) ;;
esac

MISSING=$(comm -23 <(printf '%s\n' "$DECLARED") <(printf '%s\n' "$EXPORTED"))
if [ -n "$MISSING" ]; then
  echo "$LIB does not export these functions declared in include/arcadedb.h:" >&2
  printf '  %s\n' $MISSING >&2
  exit 1
fi
echo "all $COUNT functions declared in include/arcadedb.h are exported by $LIB"
