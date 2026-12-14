## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 658425e2e26be2dfce415591efa22a383639c409. Diff base (live-resolved): 3306a9a56a8c23f813ce62b8b8e64ae65d8189db.
The change is test-only. It touches `ExistenceNotLeakedRoutesSpec.scala` and `ExistenceNotLeakedRows.scala` plus openspec artifacts. Nothing under `backend/src/main` changed.

### Phase 1: Spec Review — PASS

- **AC1 (an Output-panel row exists): met.** `seedOwned()` now inserts a `kind = 'output'` panel bound to the seeded Output, after the Output exists (`ExistenceNotLeakedRoutesSpec.scala:148-157`). Two new rows are owner-controlled and target that panel. "POST panel ask, Output panel (dashboard probed)" uses `{opanel}` with target `Dashboard`. "POST panel ask, Output panel (panel probed)" uses target `OutputPanelT` (`ExistenceNotLeakedRows.scala:161-165`).
- **AC2 (red under M2, then green): met, and I reproduced it myself.** Details are under Phase 2.
- **Driver constraint "refused at the access check, not by 503/403": honored.** The stranger arms get the gate's 404. The 503 shows up only for a caller the gate admits: the owner control, or a stranger under M2. That 503 comes from D3's hermetic `claudeConfigProvider = () => Left(...)`, which sits after the gate in `AskRoutes`. Nothing stubs past the access check.
- **Tasks:** 1.1-1.9 are all checked, and each matches the diff and the evidence files.
- **Scope:** no scope creep and no production change.
- **Regressions:** seeding the Output panel in every row changed no other row. All 72 tests in the leak spec pass, so the per-row opt-in fallback was not needed.
- **Constraints:** `workflow-state.md` `CONSTRAINTS` is `[]`. Driver constraints C1-C14 apply. The one process breach is recorded below.

### Phase 2: Code Review — PASS

I ran every gate myself, in `WORKTREE_PATH`, without pipes, and read sbt's stdout directly. Each full log was saved unfiltered and is listed under Evidence.

- **(a) M2 applied, spec at HEAD.** M2 replaces `dashboardGate(id, user).flatMap {` in `AskAccess.panelSnapshot` with `Future.successful[Either[ServiceError, Unit]](Right(())).flatMap {`. I applied it via `git apply` from a scratch patch. I ran `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.http.ExistenceNotLeakedRoutesSpec"` and it exited 1. Result: 72 tests run, 70 succeeded, 2 failed. The only failures are the two new rows, both `foreign=Outcome(503,...,"Ask is not configured") nonexistent=Outcome(404,...,"Dashboard not found"): 503 was not equal to 404 (ExistenceNotLeakedRoutesSpec.scala:239)`.
- **The old rows are still vacuous under M2.** The two text-panel rows still pass under M2, which is the vacuity the ticket describes. This independently corroborates `red-0`.
- **(b) M2 reverted.** `git apply -R` left `git diff --stat backend/src/main` empty and `git status --short` empty. I ran `testOnly com.helio.api.http.ExistenceNotLeakedRoutesSpec com.helio.api.routes.ask.* com.helio.services.ask.*`, which covers 9 suites: the leak spec, AskPinRealRouteSpec, AskRoutesSpec, AskDataServiceSpec, AskGranteeRlsSpec, AskPanelScopeSpec, AskCitationLedgerSpec, AskAccessStandingSpec and AskReasonsSpec. It exited 0 with 138 of 138 tests passing, and both new rows pass. `testOnly com.helio.api.protocols.AskSeamSpec` exited 0 with 8 of 8.
- **Spec selection rationale.** `ExistenceNotLeakedRows` is referenced only by `ExistenceNotLeakedRoutesSpec` (grep), and the seeding helpers are private to that spec. No other spec can change outcome, and the test tree compiles. `testFull` adds nothing these runs don't already cover.
- **File lengths.** By `wc -l`, the rows file is 300 lines and the spec is 351 (`check:scala-quality` counts 301 and 352). Both were already over the 250 soft budget and both stay under the ~400 split line, so no split is required. `npm run check:scala-quality` reports clean, with no FQN violation.
- **Code quality.** The changes are small and follow existing patterns. The Output-panel insert reuses the `PatchSetUndoBoundOutputPanelsSpec` column set. `{opanel}` substitution and the `OutputPanelT` case make the sealed match exhaustive. There is no dead code, no TODO and no over-engineering.
- **The tests are meaningful.** They go red under M2, green without it, and the owner controls prove the Output panel resolves as live. The executor's mutation 3 adds that a `text` panel fails the controls. I did not re-run mutation 3; the skeptic's code reading supports it.
- **Evidence honesty.** The four committed `.txt` files are filtered excerpts made with grep/tail. That breaks the no-pipe rule for test runs, but each file says on its face that it was filtered ("WARN log lines omitted", "grep-filtered to the result lines"). Every line I could check matches my own unfiltered runs exactly: the same two failing rows, the same messages, the same `:239` line, and counts of 70/2/72 and 72/72. They are honest. For the reproduced claims (red-1, green-2) and the red-0 corroboration, the unfiltered logs listed below now back them, so I am not requiring the committed files to be regenerated.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes. No servers were started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `ExistenceNotLeakedRows.scala:152`: the new comment "(The owner control is deterministic: ...)" sits after the "POST dashboard ask" row it describes. Every other comment in the table is above its row, so this one reads as if it belongs to the panel ask rows below. Consider moving it above line 151, into the existing comment block for that row.
- Process note for the orchestrator: the executor used pipes on sbt runs to produce evidence, which breaks the driver's no-pipe rule. The output itself was honest, but future evidence should be saved from unfiltered stdout.

### Evidence (unfiltered full sbt stdout, evaluator's own runs)
- `/home/matt/Development/helio/.concertino/runs/HEL-2052/evidence/eval-1-m2-applied-full.txt` (sha256 ac34370c365b3145ceec890350707bb7879c0f053393bab08248196d526c38e2)
- `/home/matt/Development/helio/.concertino/runs/HEL-2052/evidence/eval-1-green-leak-and-ask-specs-full.txt` (sha256 fd440327bc2fb432f8ee3aa6cf4f29b32c1de2278f1a9506a9480c9d0c5149e8)
- `/home/matt/Development/helio/.concertino/runs/HEL-2052/evidence/eval-1-green-askseamspec-full.txt` (sha256 312c9dbeb9d0bc5c8bffa4401f78065dd7c6104b2a956ac5bef911003066a351)

I checked these logs for secrets. The only key-like strings are "Missing required environment variable ..." messages, with no values.
