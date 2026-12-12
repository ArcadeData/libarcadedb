#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Tests that every action from outside this repository is pinned to a commit SHA, with its version in a comment.
set -uo pipefail
# shellcheck source=tests/release/lib.sh
source "$(dirname "$0")/lib.sh"
offenders=$(grep -rnE '^[[:space:]]*(- )?uses:' "$ROOT/.github" | grep -vE 'uses: \./' | grep -vE 'uses: [^@ ]+@[0-9a-f]{40} # v[0-9]')
[ -z "$offenders" ] && pass actions_pinned || fail actions_pinned "not pinned:
$offenders"
finish
