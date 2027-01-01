#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests scripts/check-api-coverage.sh on copies of the header, the smoke test and the demos.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
R=$TMP/root

# a fresh copy of what the script reads, with one function more in the header: arcadedb_ghost, which nothing calls
fixture() {
  rm -rf "$R"
  mkdir -p "$R/scripts" "$R/tests"
  cp "$ROOT/scripts/check-api-coverage.sh" "$R/scripts/"
  cp -R "$ROOT/include" "$R/include"
  cp -R "$ROOT/tests/c" "$R/tests/c"
  mkdir -p "$R/examples/c" "$R/examples/go/include" "$R/examples/rust/src"
  cp "$ROOT"/examples/c/*.[ch] "$R/examples/c/"
  cp "$ROOT"/examples/go/*.go "$R/examples/go/"
  cp "$ROOT"/examples/go/include/*.h "$R/examples/go/include/"
  cp "$ROOT"/examples/rust/src/*.rs "$R/examples/rust/src/"
  echo 'int arcadedb_ghost(int a);' >> "$R/include/arcadedb.h"
}
check() { out=$(bash "$R/scripts/check-api-coverage.sh" 2>&1); }
# the names the script lists, one per indented line
listed() { sed -n 's/^  \(arcadedb_[a-z0-9_]*\)$/\1/p' <<< "$out"; }

out=$(bash "$ROOT/scripts/check-api-coverage.sh" 2>&1) && pass repository_is_covered || fail repository_is_covered "$out"

fixture
check && fail uncalled_function_fails "$out" || { [ "$(listed)" = arcadedb_ghost ] && pass uncalled_function_fails || fail uncalled_function_fails "$out"; }

# none of these is a call
fixture
cat >> "$R/tests/c/smoke.c" << 'EOF'
/* arcadedb_ghost(1)
   arcadedb_ghost(2) */
// arcadedb_ghost(3)
static const char *ghost_text = "a \" quote, arcadedb_ghost(4)";
static int other_arcadedb_ghost(int a) { return a; }
static int arcadedb_ghost_two(int a) { return a; }
EOF
printf '// C.arcadedb_ghost(1)\nvar ghostText = `arcadedb_ghost(2)`\n' >> "$R/examples/go/main.go"
printf '// ffi::arcadedb_ghost(1)\n' >> "$R/examples/rust/src/main.rs"
echo 'int arcadedb_ghost(int a);' >> "$R/examples/go/include/arcadedb.h"
echo 'extern "C" { pub fn arcadedb_ghost(a: i32) -> i32; }' >> "$R/examples/rust/src/ffi.rs"
check && fail only_calls_count "$out" || { [ "$(listed)" = arcadedb_ghost ] && pass only_calls_count || fail only_calls_count "$out"; }

# a call in any one of the callers is enough, also after a string that looks like the start of a comment
while read -r file call; do
  fixture
  printf '%s\n' "$call" >> "$R/$file"
  check && pass "call_in_$file" || fail "call_in_$file" "$out"
done << 'EOF'
tests/c/smoke.c int f(void) { puts("http://x /*"); return arcadedb_ghost(1); }
examples/c/demo.c int f(void) { char q = '"'; return arcadedb_ghost(q); }
examples/go/main.go func f() { println("/*"); C.arcadedb_ghost(1) }
examples/go/rows.go func f() { C.arcadedb_ghost(1) }
examples/rust/src/main.rs fn f<'a>() { println!("//"); unsafe { ffi::arcadedb_ghost(1) }; }
EOF

# a function named in the header's prose is not a declaration
fixture
printf '/* arcadedb_prose() */\nint arcadedb_real(void);\n' >> "$R/include/arcadedb.h"
check
[ "$(listed)" = $'arcadedb_ghost\narcadedb_real' ] && pass ignores_header_prose || fail ignores_header_prose "$out"

# a header the extraction no longer understands must not pass as covered
fixture
echo 'int arcadedb_abi_version(void);' > "$R/include/arcadedb.h"
check && fail short_header_fails "$out" || { grep -q 'found only 1 function' <<< "$out" && pass short_header_fails || fail short_header_fails "$out"; }

fixture
rm "$R/tests/c/smoke.c"
check && fail missing_caller_fails "$out" || { grep -q 'smoke.c' <<< "$out" && pass missing_caller_fails || fail missing_caller_fails "$out"; }
finish
