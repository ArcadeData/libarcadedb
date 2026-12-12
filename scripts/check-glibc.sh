#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Fails when the built Linux libraries need a newer glibc than MAX, the floor the README states.
# Usage: scripts/check-glibc.sh [LIBDIR] [MAX]   (defaults target/lib and 2.35)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
LIBDIR=${1:-$ROOT/target/lib}
MAX=${2:-2.35}
symbols=$(objdump -T "$LIBDIR/libarcadedb.so" "$LIBDIR/libarcadedb_core.so")
needed=$(printf '%s\n' "$symbols" | grep -o -E 'GLIBC_[0-9]+(\.[0-9]+)+' | sed 's/^GLIBC_//' | sort -uV | tail -1 || true)
[ -n "$needed" ] || { echo "check-glibc: no GLIBC_ symbol found in $LIBDIR" >&2; exit 1; }
if [ "$(printf '%s\n%s\n' "$needed" "$MAX" | sort -V | tail -1)" != "$MAX" ]; then
  echo "check-glibc: the libraries need glibc $needed, above the floor $MAX" >&2
  exit 1
fi
echo "the libraries need glibc $needed (floor $MAX)"
