#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# shellcheck disable=SC2015  # pass never fails, so A && pass || fail is an if/else
# Tests that scripts/build-native.sh retries the image build once, and only on a GraalVM compiler timeout.
# Runs a copy of the script in a temporary root with a stand-in mvn and cc, so the real target/ is untouched.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
case "$(uname -s)" in Darwin) EXT=dylib ;; *) EXT=so ;; esac

mkdir -p "$TMP/bin" "$TMP/graal/bin"
cat > "$TMP/bin/cc" << 'CC'
#!/usr/bin/env bash
while [ $# -gt 0 ]; do [ "$1" = -o ] && : > "$2"; shift; done
CC
# fails on the first $FAILS calls printing $MESSAGE; counts its calls in $CALLS
cat > "$TMP/graal/bin/mvn" << 'MVN'
#!/usr/bin/env bash
echo x >> "$CALLS"
n=$(grep -c x "$CALLS")
if [ "$n" -le "$FAILS" ]; then echo "$MESSAGE"; exit 1; fi
mkdir -p target && : > "target/libarcadedb_core.$LIBEXT"
MVN
chmod +x "$TMP/bin/cc" "$TMP/graal/bin/mvn"

# build NAME FAILS MESSAGE: sets rc and calls
build() {
  local root=$TMP/$1
  mkdir -p "$root/scripts" "$root/src/main/c" "$root/include"
  cp "$ROOT/scripts/build-native.sh" "$root/scripts/"
  : > "$root/calls"
  PATH="$TMP/bin:$PATH" GRAALVM_HOME="$TMP/graal" CALLS="$root/calls" FAILS=$2 MESSAGE=$3 LIBEXT=$EXT \
    bash "$root/scripts/build-native.sh" > "$root/out" 2>&1
  rc=$?
  calls=$(grep -c x "$root/calls")
}

build alarm 1 "LoopUnswitchingPhase TIMEOUT at CompilationAlarm.checkExpiration"
[ "$rc" -eq 0 ] && [ "$calls" -eq 2 ] && pass retries_on_alarm || fail retries_on_alarm "exit $rc, $calls calls"

build other 1 "error: cannot find symbol"
[ "$rc" -eq 1 ] && [ "$calls" -eq 1 ] && pass no_retry_on_other_error || fail no_retry_on_other_error "exit $rc, $calls calls"

build always 9 "CompilationAlarm"
[ "$rc" -eq 1 ] && [ "$calls" -eq 2 ] && pass gives_up_after_one_retry || fail gives_up_after_one_retry "exit $rc, $calls calls"
finish
