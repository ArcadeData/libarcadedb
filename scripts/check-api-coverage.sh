#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Fails unless every function include/arcadedb.h declares is called by the C smoke test or by the C, Go or Rust demo.
# It proves only that a call exists in the source, not that the result is checked.
# Usage: bash scripts/check-api-coverage.sh  (plain bash, grep and perl: no native build needed)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
HEADER=$ROOT/include/arcadedb.h
# the callers: not examples/rust/src/ffi.rs and examples/go/include/arcadedb.h, which only declare the functions
CALLERS=("$ROOT/tests/c/smoke.c" "$ROOT/examples/c/demo.c" "$ROOT/examples/go/main.go" "$ROOT/examples/go/rows.go"
  "$ROOT/examples/rust/src/main.rs" "$ROOT/examples/rust/src/rows.rs")

for f in "$HEADER" "${CALLERS[@]}"; do
  [ -f "$f" ] || { echo "$f not found: update the file list of $0" >&2; exit 1; }
done

# declarations only: comments are stripped first, so a function named in prose does not count
DECLARED=$(perl -0pe 's{/\*.*?\*/}{}gs' "$HEADER" | grep -o -E 'arcadedb_[a-z0-9_]*\(' | tr -d '(' | sort -u || true)
COUNT=$(printf '%s\n' "$DECLARED" | grep -c . || true)
if [ "$COUNT" -lt 50 ]; then
  echo "found only $COUNT function declarations in $HEADER: the extraction no longer reaches the header's API" >&2
  exit 1
fi

# calls only: string and character literals go in the same pass as the comments, so a // in a string starts no comment
CALLS='
  s{/\*.*?\*/|//[^\n]*|"(?:\\.|[^"\\])*"|`[^`]*`|\x27(?:\\.|[^\x27\\])\x27}{ }gs;
  print "$1\n" while /\b(arcadedb_[a-z0-9_]+)\s*\(/g;
'
CALLED=$(perl -0ne "$CALLS" "${CALLERS[@]}" | sort -u)

MISSING=$(comm -23 <(printf '%s\n' "$DECLARED") <(printf '%s\n' "$CALLED"))
if [ -n "$MISSING" ]; then
  echo "declared in include/arcadedb.h but called by no native test or demo (add a check to tests/c/smoke.c):" >&2
  # shellcheck disable=SC2086  # one name per line
  printf '  %s\n' $MISSING >&2
  exit 1
fi
echo "the C smoke test and the demos call all $COUNT functions of include/arcadedb.h"
