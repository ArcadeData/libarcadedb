#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Tests scripts/release-check.sh against the live GitHub API and Maven Central (needs gh authenticated).
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
CHECK="$ROOT/scripts/release-check.sh"
ERR=$(mktemp)
trap 'rm -f "$ERR"' EXIT

# run NAME EXPECTED_EXIT EXPECTED_STDOUT EXPECTED_STDERR_FRAGMENT [env...] -- [args...]
run() {
  local name=$1 want_rc=$2 want_out=$3 want_err=$4; shift 4
  local envs=()
  while [ $# -gt 0 ] && [ "$1" != "--" ]; do envs+=("$1"); shift; done
  shift
  local out rc
  out=$(env ${envs[@]+"${envs[@]}"} bash "$CHECK" "$@" 2> "$ERR"); rc=$?
  if [ "$rc" -ne "$want_rc" ]; then fail "$name" "exit $rc, wanted $want_rc (stderr: $(cat "$ERR"))"; return; fi
  if [ -n "$want_out" ] && [ "$out" != "$want_out" ]; then fail "$name" "stdout '$out', wanted '$want_out'"; return; fi
  if [ -n "$want_err" ] && ! grep -qF "$want_err" "$ERR"; then fail "$name" "stderr '$(cat "$ERR")' lacks '$want_err'"; return; fi
  pass "$name"
}

LATEST=$(gh api repos/ArcadeData/arcadedb/releases/latest --jq .tag_name)
# a repository certain to have no 26.12.1 tag, so these cases don't depend on libarcadedb's own releases
NOSELF=SELF_REPO=octocat/Hello-World

run latest 0 "$LATEST" "" "$NOSELF" --
run explicit 0 26.12.1 "" "$NOSELF" -- 26.12.1
run no_upstream_release 1 "" "no release 99.0.0" "$NOSELF" -- 99.0.0
run snapshot 1 "" "no release 26.12.1-SNAPSHOT" "$NOSELF" -- 26.12.1-SNAPSHOT
run central_missing 1 "" "not on Maven Central yet, retry later" "$NOSELF" CENTRAL_BASE=https://example.invalid -- 26.12.1
run already_released 1 "" "already released" SELF_REPO=ArcadeData/arcadedb -- 26.12.1
finish
