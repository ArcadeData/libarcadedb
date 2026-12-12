# Repository Safety Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Protect `main`, release tags and the release process of the public repository.

**Architecture:** Code changes first (build retry, CI gate job, pinned actions, deploy-key push, SECURITY.md), merged by pull
request. Then an admin applies repository settings and verifies them.

**Tech Stack:** GitHub Actions, bash, `gh api`.

**Spec:** `docs/superpowers/specs/2026-12-12-public-readiness-design.md` (part 1)

## Global Constraints

- Ruleset on `main`: pull request required, **no approval required**, status checks required, no force push, no deletion.
- Release tags cannot be deleted or moved.
- Default token read-only; Actions may not approve pull requests; outside contributors need approval every time.
- The release workflow keeps committing to `main`, using a write deploy key held in environment `release` (limited to `main`).
- Release script tests live in `tests/release/`, using `lib.sh` (`pass`, `fail`, `finish`).

## Review Focus

- A release re-run after a half-finished publish (tag pushed, release missing) with the SSH checkout: still resumes.
- A real compile error must fail at once, not be retried.
- A pull request from a fork gets no secrets and still reports the required check.
- A skipped or cancelled CI job must not let the gate job report success.
- A tag ruleset must not block the release workflow from creating a new tag.

---

### Task 1: Native build survives a compiler timeout

**Files:**
- Modify: `scripts/build-native.sh`
- Create: `tests/release/test-build-retry.sh`

**Interfaces:** Produces: `build-native.sh` keeps its arguments and exit codes; it runs Maven a second time only when the
failed log contains `CompilationAlarm`.

- [ ] **Step 1: Write the failing test.** Copy `build-native.sh`, `include/` and `src/main/c/` into a temp root, so the real
  `target/` is untouched. Fake `GRAALVM_HOME/bin/mvn` counts its calls, fails on chosen calls with chosen text, and on
  success creates `target/libarcadedb_core.$EXT`. Fake `cc` on `PATH` creates its `-o` file. Cases:
  - `retries_on_alarm`: first call fails printing `CompilationAlarm` → exit 0, 2 calls.
  - `no_retry_on_other_error`: fails printing `cannot find symbol` → exit 1, 1 call.
  - `gives_up_after_one_retry`: always `CompilationAlarm` → exit 1, 2 calls.
- [ ] **Step 2:** `bash tests/release/test-build-retry.sh` → `FAIL retries_on_alarm`.
- [ ] **Step 3:** Implement the retry. Keep the first log as `$OUT/build.log.first`.
- [ ] **Step 4:** Raise the timeout. Find the exact option with
  `$GRAALVM_HOME/bin/native-image --expert-options-all | grep -i -E 'CompilationExpiration|CompilationNoProgress|CompilationAlarm'`
  and add it to the script's `NATIVE_IMAGE_OPTIONS` at three times its default.
- [ ] **Step 5:** Run the test → all `ok`. Commit `ci: retry the native build once on a compiler timeout`.

### Task 2: CI runs the release tests and has one gate check

**Files:**
- Modify: `.github/workflows/ci.yml`

**Interfaces:** Produces: job `ci-ok`, the only status check the ruleset requires. Later plans add jobs to its `needs`.

- [ ] **Step 1:** In job `jvm`, after `mvn -B verify`, add a step that runs every `tests/release/test-*.sh` and fails if any fails.
- [ ] **Step 2:** Add job `ci-ok`: `needs: [jvm, native]`, `if: always()`, fails unless every need's result is `success`.
- [ ] **Step 3:** Limit the `push` trigger to `branches: [main]`, so a pull request branch does not run CI twice.
- [ ] **Step 4:** Commit `ci: run release tests and add a single gate check`; after pushing, `gh pr checks` shows `ci-ok` passing.

### Task 3: Pin actions to commit SHAs

**Files:**
- Modify: `.github/workflows/*.yml`, `.github/actions/*/action.yml`
- Create: `tests/release/test-pinned-actions.sh`

- [ ] **Step 1: Failing test** `actions_pinned`: every `uses:` in `.github/` that does not start with `./` matches
  `@[0-9a-f]{40} # v`; print offenders.
- [ ] **Step 2:** Run it → FAIL listing the tag references.
- [ ] **Step 3:** Replace each with the SHA from `gh api repos/OWNER/REPO/commits/TAG --jq .sha`, comment with the full version.
  `dtolnay/rust-toolchain` chooses the toolchain from its ref, so when pinned add `with: toolchain: stable`; comment `# v1`.
- [ ] **Step 4:** Test → `ok`. Commit `ci: pin actions to commit SHAs`.

### Task 4: Release pushes with a deploy key

**Files:**
- Modify: `.github/workflows/release.yml` (job `publish`), `README.md` (Releases section)
- Create: `.github/workflows/release-push-check.yml`

**Interfaces:** Produces: environment `release`, secret `RELEASE_DEPLOY_KEY`.

- [ ] **Step 1:** `publish` gets `environment: release`; its checkout gets `ssh-key: ${{ secrets.RELEASE_DEPLOY_KEY }}`.
  `GH_TOKEN` stays for `gh release`. `scripts/publish-tag.sh` is unchanged.
- [ ] **Step 2:** `release-push-check.yml`: `workflow_dispatch` only, environment `release`, same checkout, bot identity as in
  `release.yml`, `git commit --allow-empty -m "chore: verify release push [skip ci]"`, `git push origin HEAD:main`.
- [ ] **Step 3:** README: state that a release needs the `release` environment and its deploy key.
- [ ] **Step 4:** `bash tests/release/test-publish-tag.sh` → all `ok`. Commit `ci: push releases with a deploy key`.

### Task 5: SECURITY.md

**Files:** Create: `SECURITY.md`

- [ ] **Step 1:** Write it: no public issues for vulnerabilities; report through
  `https://github.com/ArcadeData/libarcadedb/security/advisories/new` (preferred) or `support@arcadedb.com`; what to include
  (version, platform, reproduction); only the latest release is supported.
- [ ] **Step 2:** Commit `docs: add security policy`. Open the pull request for tasks 1-5 and wait for the merge.

### Task 6: Repository settings (admin, after the merge)

Every step changes the live repository: show the command and get confirmation first. `R=repos/ArcadeData/libarcadedb`.

- [ ] **Step 1:** Scan history: `gitleaks git --redact .` → `no leaks found`. A finding stops here: rotate that secret.
- [ ] **Step 2:** The admin creates the key and environment:
  `ssh-keygen -t ed25519 -N '' -f <scratch>/release_key`; `gh repo deploy-key add <scratch>/release_key.pub --allow-write --title release`;
  create environment `release` with a custom deployment branch policy `main`;
  `gh secret set RELEASE_DEPLOY_KEY --env release < <scratch>/release_key`; delete both key files.
- [ ] **Step 3:** `PUT $R/actions/permissions/workflow` with `default_workflow_permissions=read`,
  `can_approve_pull_request_reviews=false`; `PUT $R/actions/permissions/fork-pr-contributor-approval` with
  `approval_policy=all_external_contributors`.
- [ ] **Step 4:** `PUT $R/private-vulnerability-reporting`; `PATCH $R` with `delete_branch_on_merge=true`.
- [ ] **Step 5:** `POST $R/rulesets`, branch ruleset on `~DEFAULT_BRANCH`, enforcement `active`: rules `deletion`,
  `non_fast_forward`, `pull_request` (`required_approving_review_count: 0`), `required_status_checks` (context `ci-ok`);
  bypass actor `{"actor_type":"DeployKey","bypass_mode":"always"}`.
- [ ] **Step 6:** `POST $R/rulesets`, tag ruleset on `~ALL`: rules `deletion` and `update` (creation stays allowed), no bypass.
- [ ] **Step 7: Verify.** `gh api $R/rulesets` lists both. `git push origin <a local empty commit>:main` → rejected.
  `gh workflow run release-push-check.yml` → succeeds and the empty commit is on `main`.
  `gh api $R/community/profile` still loads and the Security tab shows "Report a vulnerability".
