# shellcheck shell=bash
# SPDX-License-Identifier: Apache-2.0
# Shared helpers for the release script tests: source it, call pass/fail, end with finish.
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
export ROOT
FAILURES=0
pass() { echo "ok $1"; }
fail() { echo "FAIL $1: $2"; FAILURES=$((FAILURES + 1)); }
finish() { [ "$FAILURES" -eq 0 ] || { echo "$FAILURES test(s) failed"; exit 1; }; }
