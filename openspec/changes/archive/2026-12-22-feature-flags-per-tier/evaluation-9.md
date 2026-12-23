## Evaluation Report — merge re-check of 357c13b15 (evaluation-9.md)

Reviewed HEAD: `357c13b158aa1b6ee19cc0d001f57d87dbe3a02a`. It is a merge commit:
- parent 1 is `fd20e74cb`, the squashed and archived branch;
- parent 2 is `37ae812dc`, main at HEL-2225;
- it brings in HEL-2231, 2228, 2210, 2213, 2233, 2222 and 2225.

The change directory is archived at `openspec/changes/archive/2026-12-22-feature-flags-per-tier`.

Every backend run, jest run and repo gate below ran in a clean scratch `git worktree add --detach` of this exact SHA, which I removed afterwards. The e2e run is the exception: it ran in the lane worktree, against an e2e backend started the C1 way (described under Phase 3). Logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2216/eval9/`.

### Phase 1: Spec Review — PASS

**1. Main to merged (`git diff 37ae812dc 357c13b15`) shows only this PR plus the three set-up fixes.**
- The branch's own change (`git diff a7a4c4c5d fd20e74cb`, where a7a4c4c5d is the merge base) touches 133 files. The merged diff touches 136: the same 133 plus `ConnectorAuthChangeCredentialSpec.scala`, `e2e/hel2225-add-source-row-cap-notice.spec.ts` and `GoogleSheetsSourceForm.rowCapNotice.test.tsx`.
- Nine files were changed on both sides:
  - `ConnectorEntityService.scala`
  - contract `SKILL.md`
  - `CONTRIBUTING.md`
  - the two hel514 specs
  - `e2e/support/hel514Sheets.ts`
  - `GoogleSheetsSourceForm.tsx`
  - `ConnectorSelectField.tsx`
  - `openspec/specs/connector-brands/spec.md`
- For each of these nine, the merged diff's `+`/`-` lines are identical to the branch's own diff.
- `git show --remerge-diff HEAD` shows exactly four hand edits on top of the automatic merge:
  - the `ConnectorEntityService` import conflict, resolved by keeping both HEL-2228's `ConnectorCredentialUse` and this branch's `FeatureFlags`;
  - the three set-up fixes.

  There is nothing else.

**2. Main's incoming changes (`git diff fd20e74cb 357c13b15 -- . ':!openspec'`) keep their behaviour.**
- `ConnectorEntityService`, compared with branch parent 1: the only difference is HEL-2228's `updateRetiringCredential` branch, inside what is now `updateChecked`.
- Compared with main parent 2: the only difference is this branch's flag layer:
  - `create` now runs `requireSheetsOn` and then `createChecked`, whose body is main's `create`;
  - `update` now computes `touchesSheets`, runs `requireSheetsOn` and then `updateChecked`, whose body is main's `update`, including HEL-2228's credential retirement.
- So a PATCH that reaches `updateChecked` behaves exactly as on main. A Sheets-touching PATCH while the flag is off is refused before the credential retirement can run, which is this PR's D4.3.

**3. The three set-up fixes still assert what their authors meant.**
- **`ConnectorAuthChangeCredentialSpec` (HEL-2228).**
  - The fix adds `featureGate = FeatureFlagTestSupport.sheetsOnGate` to the service constructor. No assertion changed.
  - I reverse-applied the fix in the scratch copy. Result: `succeeded 14, failed 6`, each `None.get` on `patch(...).toOption.get`. Each of those six cases turns a connector into an `oauthProvider: google_sheets` connector on the Sheets base URL, which the default closed gate correctly refuses.
  - The spec's intent is credential retirement when a connector becomes oauth2. That needs Sheets on, so `sheetsOnGate` is the right set-up.
- **`GoogleSheetsSourceForm.rowCapNotice.test.tsx` (HEL-2225).**
  - The fix adds `features: SHEETS_ON` to the user. No assertion changed.
  - The executor never saw this test red, so I checked it on the scratch copy. With the fix it passes 4 of 4. With the fix reverse-applied it fails 4 of 4: "Unable to find an element with the text: Google Sheets is connected.", because the grant panel is gated on `useFeature("googleSheets")` (D7).
  - The red is real and the fix is set-up only.
- **`e2e/hel2225-add-source-row-cap-notice.spec.ts`.**
  - `registerAndLogin` becomes `registerSheetsOwner` for the Sheets test only. The assertions are unchanged.
  - The e2e backend has Sheets on for the owner tier only, so without the fix the connector create answers 403.
  - The REST, BigQuery and layout tests keep `registerAndLogin`.
- **hel514 specs.** Both `connector-list` and `return` use HEL-2233's `connectAndReturn` together with this branch's `registerSheetsOwner`, and `hel514-google-sheets-form.spec.ts` uses `registerSheetsOwner`.

**4. Other incoming tests that assume Sheets is on, or depend on the fallback brand count.**
- I searched the incoming test files with `git grep -i -E "google.?sheets|sheets\.googleapis|google_sheets|brand.*(length|count)|toHaveLength\((8|9)\)"` over:
  - `App.navigation.test`
  - `AddSourceModal.restApi.connectorFailure`
  - `AddSourceModal.rowCapNotice`
  - `ConnectorSelectField.test`
  - `RestApiForm.failedList`
  - the `ValueKeyed*` and `ConnectorCredentialUseSpec` specs
  - `e2e/hel2213-*`
  - the device plan
- The only hits are the files already handled above. The full backend and jest runs below are the empirical check.

The archived change directory and the non-retired CONSTRAINTS hold. `check:openspec` and `check:spec-structure` are green.

### Phase 2: Code Review — PASS

**Backend, full suite.** I ran CI's exact partition, `HELIO_TEST_SHARD_INDEX=0..7`, `HELIO_TEST_SHARD_COUNT=8`, `testFull`. `TestShards.select` verifies that every defined suite lands in exactly one shard. Each shard ran as `nice -n 19 sbt -J-Xmx3g` in under 600 s:

| shard | suites | succeeded | failed | canceled |
| --- | --- | --- | --- | --- |
| 0 | 147 | 1165 | 0 | 2 |
| 1 | 163 | 1774 | 0 | 1 |
| 2 | 163 | 1776 | 0 | 3 |
| 3 | 163 | 1707 | 0 | 3 |
| 4 | 163 | 2035 | 0 | 1 |
| 5 | 163 | 1983 | 0 | 2 |
| 6 | 163 | 2419 | 0 | 1 |
| 7 | 163 | 1482 | 0 | 3 |
| **total** | **1288** | **14,341** | **0** | **16** |

- Aborted suites: 0.
- The 16 cancels are the env-gated measurement tests (`HELIO_MEASURE`, `*_HEAP_EVIDENCE_PATH` and similar). Cycle 3 also had exactly 16.
- 1,288 suites is cycle 3's 1,279 plus main's new suites (`ValueKeyed*`, `ValueGroupsSpec`, `ConnectorCredentialUseSpec` and others).

**Jest, full `npm test`** (root, then frontend), split with `HELIO_JEST_SHARD=1/2` and `2/2`:

| | suites | tests | failed |
| --- | --- | --- | --- |
| Root | 140 | 1,423 | 0 |
| Frontend | 1,372 | 13,740 | 0 |

The first attempt at shard 1/2 failed 28 helio-mcp suites with TS7006, because the scratch copy had no `helio-mcp/node_modules`. That was environmental: after `npm ci` in `helio-mcp`, all of them passed.

**Gates**, run in the scratch copy, all exit 0:
- `format:check`
- `typecheck`
- `check:e2e-types` (the e2e set-up fixes compile)
- `check:helio-mcp-types`
- `check:schemas`
- `check:scala-quality`
- `check:repo-integrity`
- `check:openspec`
- `check:spec-structure`
- `check:no-credential-leak`
- `check:tokens`
- `check:jest-shards`
- `eslint --max-warnings=0` on the 33 JS/TS files in `37ae812dc..HEAD`, run at both the root and in the frontend

**Code quality of the merge.**
- The import resolution keeps both sides with no duplicates.
- The set-up fixes use the existing `FeatureFlagTestSupport.sheetsOnGate`, `SHEETS_ON` and `registerSheetsOwner` helpers, with no new mechanism.
- Nothing was disclosed as skipped by a hook.

### Phase 3: UI Review — PASS (with one recorded e2e flake that I attribute to main's code, by reading the code)

**Set-up.** I followed the C1 e2e procedure:
- `stop-servers.sh`;
- `DEV_PORT=7648 BACKEND_PORT=10555 DATABASE_URL=<lane> DB_USER=$USER ANTHROPIC_API_KEY= scripts/e2e-backend.sh lane-start`, which applies `HELIO_FEATURE_FLAGS=googleSheets=owner`;
- `start-servers.sh` (it reused the backend; `assert-phase.sh servers` printed PASS);
- Playwright with 2 workers;
- `stop-servers.sh` at the end, which printed `STOPPED ports=7648,10555`.

**What ran.** `hel2225-add-source-row-cap-notice`, `hel2216-feature-flag-sheets-tile`, `hel2213-rest-connector-list-failure`, `hel2181-add-source-brand-tiles` and the three `hel514-*` specs: 32 tests in total. 31 passed and 1 failed.

**The failure is `hel514-google-sheets-connector-list.spec.ts:59`, desktop:** "a failed connector list shows the failure with Retry".
- I repeated it: `--repeat-each=4` on the whole spec gave 24 of 24 passing, and `--repeat-each=12` on that one test gave 22 of 24.
- Across all my runs that is 3 failures in 34 attempts, all desktop. The failures are at `:95` (`listGets` is not `gets + 1`) or `:97` (Retry is not focused).
- **What the traces show** (`eval9/trace/repeat4`, `repeat5`): on the return page load, `/api/connectors` is fetched twice concurrently, as is `/api/connector-brands`. That is React `StrictMode` (`main.tsx:117`) double-running the `status === "idle"` fetch effect, and both requests answer 500 about 1 ms apart. The test focuses Retry and presses Enter after the first failure renders, so it races the second one.
- **Why I attribute it to main:**
  - the failure and Retry logic it exercises (`showFailure`, `retry()`, the refocus effect) is HEL-514 and HEL-2213 code from main;
  - the assertion is HEL-514's (`git blame` gives 44cef5165);
  - this branch's only change on that path is the D7a filter on `brandConnectors` (oauth2 connectors only under an oauth2 brand) and gating the grant panel. Neither touches fetching, failure rendering or focus.
  - I did not run main's frontend locally to confirm this; it would have needed a dev server started outside the canonical scripts. The attribution rests on reading the code and the traces.
- **CI evidence:** main's CI passed on 37ae812dc, cf912ba6a and 3d3f9808d. In the earlier main run 51084778537, this test failed at the pre-HEL-2233 round-trip wait, not at this focus step. As the orchestrator said, CI is the measurement for hel514 timing.

**The other checks:**
- free user versus owner tile (hel2216);
- row-cap notice for REST, Sheets and BigQuery, plus the toast layout in both themes at desktop and phone sizes (hel2225);
- the REST failed-list and Retry flow in light and dark at desktop and phone sizes (hel2213);
- the brand tiles at 390 px (hel2181);
- the hel514 round trip, no-grant, keyboard and detached flows.

All of these passed.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- Follow-up for main, not for this PR: `hel514-google-sheets-connector-list.spec.ts:59` races the duplicated `/api/connectors` fetch that StrictMode causes in dev mode. Before focusing Retry, wait until both initial requests have settled (for example `expect.poll(() => listGets).toBe(2)` after the alert appears). Alternatively, have `fetchConnectors` skip a dispatch while one is already in flight. If the merged PR's CI e2e fails at `:95` or `:97`, that is this pre-existing race; re-run the shard rather than treating it as a defect in the PR.
