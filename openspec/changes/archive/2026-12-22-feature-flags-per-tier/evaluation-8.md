## Evaluation Report — Cycle 3, test-only re-check of 1095d2780 (evaluation-8.md)

Reviewed HEAD: `1095d2780af5980d9f05468645cf6fe775aa6dd2`. This round answers skeptic-final-3.md under the owner's ruling:
- `sheetsOff` is explicitly off for every tier;
- the pins that depended on the shipped default get explicit inputs, and no default pin is kept;
- the run spec uses `FeatureFlags.GoogleSheetsOffMessage`;
- the one-line toggle `onFor = Set()` to `Set(UserTier.Owner)` leaves the whole suite green.

### Phase 1: Spec Review — PASS

**Scope.** `git diff --name-only 1580e4ea6..HEAD` contains four `backend/src/test/**` files, `files-modified.md` and four evidence logs. It touches no app code, no schema, no migration and no frontend.

**Each part of the ruling, checked against the diff:**
- `FeatureFlagTestSupport.sheetsOff` is now `sheets("none")`, built through the override like `sheetsOn` and `sheetsOwnerOnly`, so it no longer follows `FeatureFlagResolver.default`.
- `FeatureFlagResolverSpec` drops "have Google Sheets off for every tier", which read `FeatureFlagResolver.default`.
- `FeatureFlagWiringSpec` gives its two tests that relied on the default an explicit `HELIO_FEATURE_FLAGS=googleSheets=none`.
- `FeatureFlagSheetsRunSpec:167` reads `OffText = FeatureFlags.GoogleSheetsOffMessage`.

**Is any shipped-value pin left?** `git grep FeatureFlagResolver.default` across `backend/src/test` leaves two uses:
- `FeatureFlagResolverSpec:43` checks that `forTier` returns every declared flag name. It does not depend on the values.
- `LoginLockoutRoutesSupport:56` is a parameter default for specs that never look at Sheets.

Neither one asserts off. The toggle run below shows empirically that no spec relies on the default meaning off.

**Do the remaining Resolver and Wiring tests still test real behaviour?** Yes:
- The Resolver tests run against the synthetic `Alpha`/`Beta` flags. They cover:
  - the config as written (`:49`, `:60`);
  - an override that replaces `onFor` (`:68`, `:77`/`:79`, `:84`);
  - malformed, unknown and blank input producing WARNs (`:92`, `:101`);
  - readiness `Missing` forcing a flag off with a WARN only when it is on (`:110`, `:120`, `:125`, `:131`);
  - unique camelCase names.
- None of these depends on the shipped Sheets value.
- Wiring `:71` "not warn about HELIO_APP_URL while Sheets is off" still guards the `onForAnyTier &&` condition in `FeatureFlagWiring.scala:22`. With the override `none` it would go red if that condition were dropped.
- Wiring `:28` now covers override `none` plus missing readiness, with no WARN.
- The behaviour the removed pin checked (production ships off) is a config value, not logic. The owner ruled that it is not pinned.

**Is the e2e reasoning sound?** Yes:
- `FeatureFlagResolver.applyOverride` starts from `onFor` and does `acc.updated(name, tiers)` for each named flag, so an override replaces the code value outright.
- `scripts/e2e-backend.sh:73` sets `HELIO_FEATURE_FLAGS=googleSheets=owner` and a placeholder `GOOGLE_SHEETS_REDIRECT_URI`, so readiness is Ready, given the client id and secret the backend needs to boot.
- The effective set is therefore `{Owner}` whether `onFor` is `Set()` or `Set(UserTier.Owner)`. Under this toggle the e2e backend is identical, so not running e2e under the toggle leaves no gap.
- For the same reason the frontend jest run under the toggle (241 passed) is not evidence about the toggle. The frontend has no `onFor` and reads `features` from `/me`. It is harmless, but it proves nothing about the toggle.

The non-retired CONSTRAINTS hold.

### Phase 2: Code Review — PASS

**My own toggle probe.**
- **Setup.** I made a scratch `git worktree add --detach` of 1095d2780 at `.concertino/scratch/HEL-2216/eval8/wt` and applied the one-line toggle with `git apply` (`eval8/toggle.patch`). I ran sbt as `nice -n 19 sbt -J-Xmx3g`, with the lane `DATABASE_URL`.
- **(i) HEAD tests under the toggle: green.** I ran the executor's 13 HEL-2216 specs plus the 3 suites its shards missed (see below): `Suites: completed 16, aborted 0` and `Tests: succeeded 134, failed 0`. 134 is 119 + 15.
- **(ii) Control: the pre-round tests under the same toggle go red.** I put back `backend/src/test` from 1580e4ea6 in the same scratch worktree and ran `FeatureFlagResolverSpec`, `FeatureFlagWiringSpec` and `FeatureFlagSeamSpec`: `Tests: succeeded 23, failed 5`. The five failures are the shipped-value pin, the two Wiring tests that relied on the default, and the two Seam "off" fixture tests. So the toggle really took effect, and the new tests are what turn it green.
- **Cleanup.** I removed the scratch worktree with `git worktree remove --force`; `git worktree list` no longer shows it.
- **Logs:** `/home/matt/Development/helio/.concertino/scratch/HEL-2216/eval8/toggle-specs.txt` and `toggle-red-control.txt`.

**The executor's claims, checked against its runner-written logs:**
- **(a) Red:** `toggle-a-red-specs.txt` shows `succeeded 106, failed 14` over 13 suites, and I read the 14 `FAILED` names. All of them are default-dependent "off" cases. The run was on `scratch/HEL-2216/wt-red`, and that worktree is gone.
- **(b) Green:** `toggle-b-green-specs.txt` shows 119/119. The full toggle run (`toggle-b-full-1, 2a, 2b, 3-6`) has 0 failed, 0 aborted and no `[error]` lines: 14,225 tests in 1,276 suites. `toggle-b-full-2.txt` has no summary block; it was superseded by `2a`/`2b`. I checked that `tests.patch` (the scratch patch the toggle runs used) is identical, line for line, to the committed test diff.
- **(d) No toggle:** the `notoggle-d-full-*` logs were run in the lane worktree. They show the same 14,225 tests, the same 1,276 suites, and the same per-shard counts as the toggle run (1173/862/935/1699/2298/5898/1360). `notoggle-d-specs` shows 119/119.

**Tracing the 14,241 to 14,225 gap.** My cycle-3 run (`eval3/sbt-1..6`) has 14,241 tests in 1,279 suites. I diffed the suite names (`eval8/c3.suites` against `tog.suites` and `no.suites`). The toggle and no-toggle runs have identical suite sets with no duplicates. Exactly three suites from cycle 3 are missing from both:

| Suite | Tests | Where it lives |
| --- | --- | --- |
| `com.helio.api.routes.ResourceTaggingSpec` | 7 | `api/routes/` itself, not a subpackage |
| `com.helio.api.routes.RunResponseMarshallingSpec` | 6 | `api/routes/` itself |
| `com.helio.api.routes.ServiceResponseUnavailableSpec` | 2 | `api/routes/` itself |

- 7 + 6 + 2 = 15, plus the one removed pin = 16. The gap is fully accounted for.
- No suite failed silently or aborted. These three were never selected, because the executor's shard patterns did not cover suites that sit directly in `com.helio.api.routes`.
- I closed the gap myself. They pass under the toggle (in the 134 above). On the lane without the toggle, the same three plus the three changed specs show `Suites: completed 6`, `Tests: succeeded 40, failed 0` (`eval8/notoggle-lane.txt`).
- So the full suite is green under the toggle and green without it.

**Gates, run fresh in the lane worktree** (output in `eval8/gate-*.txt`), all exit 0:
- `format:check`
- `check:repo-integrity`
- `check:no-credential-leak`, with 21,294 delivery-evidence files scanned and 0 violations, so the new logs are clean
- `check:openspec`
- `check:spec-structure`
- `check:scala-quality` (clean, soft warnings only)

**Code quality of the test diff:**
- The imports are explicit and there are no FQNs.
- The `sheetsOff` comment now states the right invariant.
- The renamed test titles describe what they assert.
- No hooks were skipped; nothing is disclosed in `files-modified.md` or the commit message.

### Phase 3: UI Review — N/A

This round has no `frontend/**`, routes, schemas or `openspec/specs/**` change.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- Fix the executor's full-suite shard patterns before they are reused in this lane or the next one: they skip suites that sit directly in `com.helio.api.routes` (three suites, 15 tests). Here the gap is closed by this report's own run, so nothing needs to change in the PR.
- `evidence/toggle-green-full-shard5.txt` is 4.5 MB. There is precedent in archived changes (up to about 7.7 MB), and every gate passes. A trimmed excerpt with the summary block plus the Sheets suites would carry the same proof.
