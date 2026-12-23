## Skeptic Report — final gate (round 6, skeptic-final-6.md)

Reviewed HEAD `4dad8fff4e634d5eae8b84ef8ae174a008fbf026`. That is the fix `99ae4c3bb`, the red test `cb84ee736`, the merge `e17d9572d` of origin/main at HEL-2215, and the evaluation-10 report.
- Base resolved live with `resolve-review-base.sh`: `ed3de9e81` (origin/main, HEL-2215), exit 0.
- The working tree was clean, and HEAD did not change during the review.
- Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2216/evidence/.concertino/scratch/HEL-2216/skeptic6/` (cited below as `ev/`).

### What I verified (with evidence)

**1. The round-5 defect is gone.**
- **The code.** `AddSourceModal.tsx:91` sets `awaitingBrand = !brandsSettled && !brands.some(b => b.id === brandId)`. The render chain is `brandForm && selectedBrand ? … : awaitingBrand ? <Loading…> : …`. While a brand is pending, `selectedBrand` falls back to `rest_api`, which has no `BRAND_FORMS` entry (only `google_sheets` has one, `brandForms.ts`). So the Loading branch is reached before the REST branch, and `configureFooter` is also withheld (`!awaitingBrand`). Sheets is still absent from `FALLBACK_CONNECTOR_BRANDS`, because `connectorBrands.ts` is unchanged by the fix.
- **A fresh trace on HEAD.** I ran `:59` desktop with `--trace=on` (`ev/trace-59-pass.zip`).
  - The DOM snapshot `after@call@94` (the dialog right after the return from Google) contains "Loading…". It contains no "Endpoint path" and no `id="source-name"`.
  - The only "Endpoint path" in the whole trace is at `after@call@50`, which is the first ordinary open, before the Sheets tile is picked. That is correct.
- **Screencast frames:**
  - `ev/return-loading.jpeg`: the fallback tiles, no tile selected, and "Loading…" under the "Your form is back as you left it." toast. No REST form.
  - `ev/return-sheets-form.jpeg`: about 140 ms later, the Google Sheets tile is selected, and the name "Failed list", the URL, the tab and the connector failure alert with Retry are all restored.
- **e2e, `:59` desktop, `--repeat-each=16 --workers=2`, lane-start owner backend:** `16 passed (1.7m)`, rc=0 (`ev/e2e-59-repeat16.txt`). Before the fix, round 5 saw 3 of 16 fail and evaluation-9 saw 3 of 34. With the evaluator's own 16 of 16, that makes 32 clean runs. At the old rate of about 19 percent, 32 clean runs would happen by chance about 0.1 percent of the time.
  - A first attempt failed every run at `e2e/support/db.cjs:70`, "no database URL", before any app step. My Playwright command had not exported `DATABASE_URL`/`DB_USER`. With them exported, the re-run gave the result above. That failure was in my measurement setup, not in the work.

**2. Can "Loading…" stick? No, in every case the app controls.**
- In `useConnectorBrands.ts`, `settled: true` is set in both `.then` and `.catch`, each guarded by the effect's own `cancelled`.
  - A StrictMode double effect cancels only the first run. The second run fetches and settles.
  - A remount starts again from `settled: false`, with a fresh fetch.
- After settling, a brand that is absent falls back to REST. Jest tests 2 and 3 cover a failed list and a list without Sheets.
- **Feature answers.** `useFeatureGatedBrands` could hide Sheets while the user's `features` are missing, which would bring back a REST fallback after settling. `features` comes from `state.auth.currentUser`, and `ProtectedRoute` renders nothing under `/sources` until auth has resolved. So the answers are always present when the modal mounts, and this case cannot happen.

**3. Can a non-reopen open hit the pending path? No.**
- `brandId` starts as `reopened?.brandId ?? "rest_api"`, and `rest_api` is in the fallback list (`connectorBrands.ts:39`).
- `selectBrand` only ever receives ids from the rendered tiles, which are `brands`.
- So `awaitingBrand` can only be true for a modal reopened on a brand that is not in the fallback list. The trace confirms it: the first open at `call@50` showed the REST form with no Loading.

**4. `SourceNameField` keeps the old behaviour.**
- I compared the diff of `99ae4c3bb` line by line with the four removed blocks. They have the same wrapper and label classes, the same `htmlFor={id}` and "Source name" text, and the same `TextField` with `ref`, `id`, `value`, `onChange`, `placeholder`, `aria-label="Source name"` and `aria-invalid`.
- The ids and placeholders passed in are the same as before.
- `AddSourceModal.tsx` is now 386 lines. No TS or Scala file changed in this PR is over 400 lines.

**5. The red-first test.**
- On HEAD, the three tests in `AddSourceModal.reopenPending.test.tsx` pass. Together with the other suites I ran (AddSourceModal*, featureFlags, useFeature, sheetsClientGate, connectorBrands, googleSheets, SourceBrandPicker), the result was `Test Suites: 25 passed, Tests: 246 passed`, rc=0 (`ev/jest.txt`).
- I did not re-run the final test file against the pre-fix code myself.
  - The evaluator reports doing it in a scratch worktree, with `1 failed, 2 passed`.
  - The test asserts `restFieldsShown() === false` and "Loading…" while the list is pending. The pre-fix modal resolves an unknown brand to `rest_api` and has no Loading branch, so the first test must fail on it. I accept that red from the code.

**6. The evaluator's note about the missing timeout: acceptable, not a defect.**
- `httpClient` has no request timeout. So if `/api/connector-brands` never answers, a reopened Sheets modal keeps showing "Loading…".
- The user is not trapped. The tile picker is rendered and works, the close button and Escape work, and picking any tile replaces the Loading line.
- The same request hanging also leaves the REST form's own `/api/connectors` call and the rest of the app stuck. This is the app-wide no-timeout posture, not something this PR introduces.
- Before the fix, the same hang showed the wrong form (REST) for good. A neutral line is the safer of the two.
- MINOR at most.

**7. The HEL-2215 merge keeps both sides' behaviour.**
- `git show --remerge-diff e17d9572d` shows exactly four conflict hunks and no other hand edit:
  - `ApiRoutes.scala`: imports both `SchemaUnits` and `FeatureFlagResolver`; the constructor has `featureFlags` (now followed by a comma) and `schemaUnits`.
  - `ApiRoutesTree.scala`: `SourceRoutes` and `SourcePreviewRoutes` take HEL-2215's `schemaUnits`, and `ConnectorRoutes` keeps `featureGate`.
  - `SourceReadLimits.isLimitError`: keeps `e == FeatureFlags.GoogleSheetsOffMessage` and adds `SchemaReadLimits.isLimitError(e)`.
  - `SourceService.scala` imports: `AuthRefusal`, `FeatureGate` and `SchemaUnit`.
- Of the HEL-2215 test files, only `DefaultReadPoolsSpec` and `ReplyColumnCapSpec` mention anything in this PR's area, and both only through `isLimitError`, which does not depend on the flag.
- **Backend, fresh on HEAD:** `testOnly *FeatureFlag* *DefaultReadPoolsSpec *ReplyColumnCapSpec *SourceReadLimits* *ConnectorRoutesSpec *ConnectorAuthChangeCredentialSpec *GoogleSheets*` gave `Suites: completed 28, aborted 0` and `Tests: succeeded 262, failed 0`, rc=0 (`ev/sbt.txt`).
- The evaluator's 8-shard full run (14,504 tests, 0 failed) is pasted as a per-shard table with log paths. I did not re-run it.

**8. Rounds 1 to 5 still hold.**
- **Scope.** The fix touches only `useConnectorBrands.ts`, `AddSourceModal.tsx`, the new `SourceNameField.tsx` and the new test, plus evidence. `FeatureFlags.scala`, the resolver, the gate, the routes, MCP and the docs are unchanged since round 5.
- **The one-line toggle.** Round 4 showed that editing `onFor` in `FeatureFlags.scala` alone keeps every Sheets and flag spec green. That still holds, because the only HEL-2215 specs that touch this area, `DefaultReadPoolsSpec` and `ReplyColumnCapSpec`, do not depend on the flag, and `ConnectorAuthChangeCredentialSpec` sets its gate explicitly. I did not edit code to re-probe it, because I am read-only.
- **e2e set, once each** (hel514 return, connector-list and form; hel2213; hel2216; hel2181; hel2225): `32 passed (2.6m)`, rc=0 (`ev/e2e-once.txt`).

**9. Design judgment.**
- The Loading line uses the existing `add-source-modal__preview-hint` class (`--text-sm`, `--app-text-muted`). These are tokens only, so the dark theme follows. The same plain "Loading…" text is already used in `DatasetRowGrid`, `OutputControlsEditor` and `ConnectorCompletionPage`.
- It shows for about 150 to 250 ms, and the modal then grows to the full Sheets form. That is acceptable, and much better than a wrong form under a "form is back" toast.

**Process.** The servers were started via `stop-servers.sh`, then the C1 `lane-start`, then `start-servers.sh` (which reused the backend; `assert-phase.sh servers` gave PASS). I stopped them with `stop-servers.sh` (`STOPPED ports=7648,10555`), and both ports answer 000.

### Verdict: CONFIRM

The round-5 defect is fixed exactly within the approved scope. A modal reopened on Sheets shows a neutral Loading line, never the REST form, until the brand list settles. A failed list, or a list without Sheets, falls back to REST. Sheets stays out of the fallback list. The red-first test exists, and `:59` desktop gave 16 of 16 in my run as well. No new defect was found. The merge keeps both sides.

### Non-blocking notes
- MINOR: the pending state is plain "Loading…" text. DESIGN.md section 7 prefers the Spinner or a skeleton, but sibling screens use the same text. A `Spinner` would align better if the modal is touched again.
- MINOR: a `/api/connector-brands` request that never answers keeps "Loading…" up on a reopened Sheets modal. The picker and close still work, and this follows from the app-wide lack of an `httpClient` timeout. Park it as an app-wide request-timeout follow-up, not a fix specific to this PR.
- MINOR, carried over: the import order in `ConnectorEntityService.scala`; the merge and fix commits were made with `git commit -n` (disclosed, CON-313 not synced); the flag-value prose in `helio-env-vars/SKILL.md` and `docs/feature-flags.md` will go stale after the owner flips the flag.
