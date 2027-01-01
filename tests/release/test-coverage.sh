#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests the coverage mode of scripts/build-native.sh, and scripts/native-coverage.sh, without a native build: both run as
# copies in a temporary root with stand-in tools. The coverage job of ci.yml runs them for real.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
case "$(uname -s)" in Darwin) EXT=dylib ;; *) EXT=so ;; esac

# ---- scripts/build-native.sh ----

mkdir -p "$TMP/bin" "$TMP/graal/bin" "$TMP/win"
# logs its arguments in $LOG, one call per line, and creates its output file
cat > "$TMP/bin/cc" << 'CC'
#!/usr/bin/env bash
if [ "$1" = --version ]; then echo "$CC_VERSION"; exit 0; fi
echo "cc $*" >> "$LOG"
while [ $# -gt 0 ]; do [ "$1" = -o ] && : > "$2"; shift; done
CC
# like JaCoCo, fails when the classes of an earlier build are still there
cat > "$TMP/graal/bin/mvn" << 'MVN'
#!/usr/bin/env bash
echo "mvn $* NATIVE_IMAGE_OPTIONS=$NATIVE_IMAGE_OPTIONS" >> "$LOG"
dir=target
case "$*" in
  *native-coverage*)
    dir=target/coverage-build
    if [ -e "$dir/classes" ]; then echo "already instrumented"; exit 1; fi
    ;;
esac
mkdir -p "$dir/classes" && : > "$dir/libarcadedb_core.$LIBEXT"
MVN
printf '#!/bin/sh\necho MINGW64_NT-10.0-26100\n' > "$TMP/win/uname"
chmod +x "$TMP/bin/cc" "$TMP/graal/bin/mvn" "$TMP/win/uname"

# build ROOTNAME COVERAGE CC_VERSION [PATHDIR]: sets rc, root and log
build() {
  root=$TMP/$1
  log=$root/log
  mkdir -p "$root/scripts" "$root/src/main/c" "$root/include"
  cp "$ROOT/scripts/build-native.sh" "$root/scripts/"
  : > "$log"
  PATH="${4:+$4:}$TMP/bin:$PATH" GRAALVM_HOME="$TMP/graal" LOG="$log" LIBEXT=$EXT COVERAGE=$2 CC_VERSION=$3 \
    NATIVE_IMAGE_OPTIONS=-H:Mine bash "$root/scripts/build-native.sh" > "$root/out" 2>&1
  rc=$?
}
GCC="cc (Ubuntu 11.4.0) 11.4.0"

build plain 0 "$GCC"
[ "$rc" -eq 0 ] && [ -f "$root/target/lib/libarcadedb.$EXT" ] && [ -f "$root/target/lib/libarcadedb_core.$EXT" ] \
  && grep -q -- '-fPIC -O2 ' "$log" && grep -q -- ' -Pnative -DskipTests' "$log" \
  && pass plain_build || fail plain_build "exit $rc: $(cat "$root/out" "$log")"
grep -q -i -E 'coverage|jacoco|-Ob|-O0|profile-update' "$log" && fail plain_has_no_coverage "$(cat "$log")" || pass plain_has_no_coverage

build cov 1 "$GCC"
[ "$rc" -eq 0 ] && [ -f "$root/target/coverage-lib/libarcadedb.$EXT" ] && [ -f "$root/target/coverage-lib/libarcadedb_core.$EXT" ] \
  && [ ! -e "$root/target/lib" ] && [ ! -e "$root/target/classes" ] \
  && pass coverage_has_own_directories || fail coverage_has_own_directories "exit $rc: $(cat "$root/out")"
grep -q -- '-O0 -g --coverage -DARCADEDB_COVERAGE -fprofile-update=atomic .*-o .*/coverage-build/shim.o' "$log" \
  && pass coverage_shim_flags || fail coverage_shim_flags "$(cat "$log")"
grep -q -- 'cc -shared .* --coverage' "$log" && pass coverage_shim_link || fail coverage_shim_link "$(cat "$log")"
grep -q -- ' -Pnative,native-coverage .*-Ob --initialize-at-build-time=org.jacoco.agent.rt -J-Djacoco-agent.output=none -H:Mine' "$log" \
  && pass coverage_image_options || fail coverage_image_options "$(cat "$log")"

build cov 1 "Apple clang version 21.0.0"
[ "$rc" -eq 0 ] && pass coverage_builds_again || fail coverage_builds_again "exit $rc: $(cat "$root/out")"
grep -q profile-update "$log" && fail clang_flags "$(cat "$log")" || pass clang_flags

build win 1 "$GCC" "$TMP/win"
[ "$rc" -eq 1 ] && grep -qF "Linux and macOS only" "$root/out" && [ ! -s "$log" ] \
  && pass rejects_windows || fail rejects_windows "exit $rc: $(cat "$root/out")"

# ---- scripts/native-coverage.sh ----

# a program of the C tests: writes its counters unless $NO_EXEC names it, fails when $BROKEN names it
program() {
  mkdir -p "$(dirname "$2")"
  cat > "$2" << PROGRAM
#!/usr/bin/env bash
[ "\${NO_EXEC:-}" = $1 ] || echo $1 > "\$ARCADEDB_COVERAGE_FILE"
echo $1 >> "$TMP/rep/target/coverage-build/shim.gcda"
[ "\${BROKEN:-}" != $1 ]
PROGRAM
}
rep=$TMP/rep
entry=src/main/java/com/arcadedb/nativelib/entry
mkdir -p "$rep/scripts" "$rep/$entry" "$rep/target/coverage-lib" "$rep/target/coverage-build/generated-classes/jacoco" "$TMP/tools"
cp "$ROOT/scripts/native-coverage.sh" "$rep/scripts/"
cp "$ROOT/$entry/RawEntryPoints.java" "$rep/$entry/"
touch "$rep/target/coverage-build/shim.gcno" "$rep/target/coverage-build/jacococli.jar"
program smoke "$rep/scripts/run-c-smoke.sh"
program demo "$rep/examples/c/run.sh"
# the reports in the form that JaCoCo and gcovr write them; $CSTRINGS_LINES is the number of lines run in CStrings
cat > "$TMP/tools/java" << 'JAVA'
#!/usr/bin/env bash
args="$*"
while [ "$1" != --xml ]; do shift; done
case "$args" in *smoke.exec*demo.exec*generated-classes/jacoco*) ;; *) echo "bad arguments: $args" >&2; exit 1 ;; esac
m() { printf '<method name="%s" desc="()I" line="1"><counter type="LINE" missed="%s" covered="%s"/><counter type="METHOD" missed="%s" covered="%s"/></method>' "$1" "$2" "$3" "$2" "$3"; }
{
  printf '<?xml version="1.0"?><report name="x"><package name="com/arcadedb/nativelib/entry">'
  printf '<class name="com/arcadedb/nativelib/entry/RawEntryPoints" sourcefilename="RawEntryPoints.java">'
  m '&lt;clinit&gt;' 0 1; m index 1 0; m valueTime 1 0; m valueKind 0 1; m putRid 1 0
  printf '<counter type="LINE" missed="9" covered="9"/></class>'
  printf '<sourcefile name="CStrings.java"><line nr="1" mi="0" ci="2" mb="0" cb="0"/><counter type="LINE" missed="16" covered="%s"/></sourcefile>' "${CSTRINGS_LINES:-70}"
  printf '<sourcefile name="RawEntryPoints.java"><counter type="INSTRUCTION" missed="5" covered="6"/><counter type="BRANCH" missed="28" covered="40"/><counter type="LINE" missed="116" covered="197"/></sourcefile>'
  printf '</package><counter type="LINE" missed="1" covered="1"/></report>'
} > "$2"
JAVA
cat > "$TMP/tools/gcovr" << 'GCOVR'
#!/usr/bin/env bash
while [ "$1" != --cobertura ]; do shift; done
printf '<?xml version="1.0"?>\n<!DOCTYPE coverage SYSTEM "x">\n<coverage line-rate="0.9" branch-rate="0.5" lines-covered="238" lines-valid="260" branches-covered="141" branches-valid="280" complexity="0.0">\n</coverage>\n' > "$2"
GCOVR
chmod +x "$TMP/tools/java" "$TMP/tools/gcovr"

# report [VAR=VALUE]: sets rc and out
report() {
  out=$(env -u GRAALVM_HOME PATH="$TMP/tools:$PATH" "$@" bash "$rep/scripts/native-coverage.sh" 2>&1)
  rc=$?
}

echo old > "$rep/target/coverage-build/shim.gcda"
report A=b
[ "$rc" -eq 0 ] && pass report || fail report "exit $rc: $out"
grep -q -E '^shim\.c +lines +238 of +260 \( *91\.5%\) +branches +141 of +280 \( *50\.4%\)' <<< "$out" \
  && grep -q -E '^RawEntryPoints\.java +lines +197 of +313 .*branches +40 of +68 ' <<< "$out" \
  && grep -q -E '^CStrings\.java +lines +70 of +86 .*branches +0 of +0 ' <<< "$out" \
  && pass summary || fail summary "$out"
never=$(sed -n '/^entry points that never ran/,/^reports/p' <<< "$out" | grep '^  ')
[ "$never" = "$(printf '  arcadedb_params_put_rid\n  arcadedb_value_time')" ] && pass never_ran || fail never_ran "$never"
[ "$(cat "$rep/target/coverage-build/shim.gcda")" = "$(printf 'smoke\ndemo')" ] && pass drops_old_counters || fail drops_old_counters "shim.gcda kept"

report NO_EXEC=demo
[ "$rc" -eq 1 ] && grep -qF "demo wrote no coverage" <<< "$out" && pass missing_file || fail missing_file "exit $rc: $out"
report BROKEN=smoke
[ "$rc" -eq 1 ] && grep -qF "smoke failed" <<< "$out" && pass failed_program || fail failed_program "exit $rc: $out"
report CSTRINGS_LINES=0
[ "$rc" -eq 1 ] && grep -qF "no coverage of CStrings.java" <<< "$out" && pass zero_coverage || fail zero_coverage "exit $rc: $out"
rm "$rep/target/coverage-build/shim.gcno"
report A=b
[ "$rc" -eq 1 ] && grep -qF "run COVERAGE=1 scripts/build-native.sh first" <<< "$out" && pass not_built || fail not_built "exit $rc: $out"
finish
