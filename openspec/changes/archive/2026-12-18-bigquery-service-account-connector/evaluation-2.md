## Evaluation Report — Cycle 2 (evaluation-2.md)

This review covers HEAD `778cb5e63f2825056966c2b733492abb72964b3c`. The cycle-2 delta is `e493260a7..778cb5e63`. The live base is `1a3b2c4459c97b7194f62723ac355a70f4694ac4`, and origin/main has not moved. The worktree stayed clean and HEAD did not change during the review.

### Fresh gate runs (the evaluator's own, cycle 2)

| Gate | Result |
| --- | --- |
| `npm run lint` | Exit 1. There are exactly 24 errors, and all of them are in the gitignored `scripts/concertino/**/*.cjs` (CON-313). There are 0 in the diff. |
| `format:check`, `typecheck`, `check:e2e-types`, `check:scala-quality`, `check:openspec` | Pass |
| Frontend jest (3 workers, lane DB) | 1341 suites and 13462 tests pass. `BigQueryForm.test.tsx` is included. |
| `npm --prefix frontend run build` | Pass |
| Backend `testOnly` over every package the delta touches or that calls into it: `domain.connectors.*`, `domain.engine.*`, `services.sources.*`, `services.workspace.*`, `infrastructure.persistence.*`, `api.routes.sources.*` (`nice -n 19 sbt -J-Xmx3g`, lane DB) | 393 suites and 5398 tests. 0 failed and 0 aborted, in 524 s. The run includes the new "byte estimate is absent or unparseable" test, plus BigQueryConnectorDriverSpec, BigQuerySourceServiceSpec and WorkspaceTeardownServiceSpec. |
| e2e on 5959/8866, lane DB, 2 workers | hel527, hel2181 brand tiles and hel2034 spacing (desktop and phone): 10/10 pass. |

Why a scoped backend run is enough here: the delta's Scala changes are three things. One is a refusal branch in `BigQueryReader.dryRun`. One is a type parameter on `insertWithCredential`, which has a single production caller (`SourceBigQueryOps`) and one spec caller, both found by `git grep`. The third is doc comments. The full backend suite (1222 suites, 0 failed) was green on cycle 1 at `e493260a7`. Every package that compiles against or exercises the changed code was re-run above. Logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-527/eval/c2-*.txt`.

### Phase 1: Spec Review — PASS

Cycle-1 change request 3 is resolved:
- The scaladoc at `DataSourceWriteOps.scala:94-96` now names all three removal paths: `delete`, the tagged teardown and the V92 cascade.
- README.md:55-57 adds `WorkspaceTeardownRepository` and V92.
- design.md D7 now says `ApiRoutesPipelineWiring`.
- `files-modified.md` now says every commit used `-n`. That matches `git log`: all five commit messages disclose it.

The new fail-closed estimate (absent or unparseable `totalBytesProcessed` → refusal) tightens C101, and the spec text still holds ("refused when the estimate exceeds 1 GiB"). The discovery excerpt types the field as an int64 string, and the stub sends a string, so the numeric-`12` case in the new test refusing is correct and conservative. All C101–C106 constraints remain honoured.

Orchestrator claim (5) checked: `createSqlSource` (sourcesSlice.ts:101-111) returns `result.source` and drops `fetchError`. `createBigQuerySource` does the same. BigQuery therefore matches the existing SQL behaviour. This stays a non-blocking note, as it was in cycle 1.

### Phase 2: Code Review — PASS

- CR1 is resolved. `BigQueryForm.tsx:137-142` now uses the shared `SegmentedRadioGroup` (`READ_MODES: SegmentedOption<ReadMode>[]`). The hand-rolled buttons are gone. Jest asserts that exactly one radio is checked before and after switching. The e2e asserts `toBeChecked` / `not.toBeChecked` against the running app, and it passed in my run.
- CR2 is resolved. `insertWithCredential[S <: DataSource](...)(build: ConnectorCredentialId => S): Future[S]` (`DataSourceWriteOps.scala:110-112`), and `SourceBigQueryOps.scala:46` uses `inserted.config` with no cast. `git grep asInstanceOf` over the BigQuery files finds no hits.
- Fail-closed estimate (`BigQueryReader.scala:64-69`): red first. `evidence/red-cycle2-absent-estimate.txt` shows the new test failing (1 of 22) against the old `getOrElse(0L)`. It is green now. Nothing is sent after a refusal (`realQueries shouldBe empty`).
- Hook bypass: commit `778cb5e63` discloses `-n` for CON-313 only. My fresh lint confirms the only failures are the rendered-script errors.
- File sizes did not grow past any limit (BigQueryForm.tsx shrank).

### Phase 3: UI Review — PASS

Fresh servers were started on 5959/8866 with start-servers.sh and the lane DB (PIDs 1178521 and 1178735, stopped afterwards with stop-servers.sh). The e2e run against them confirms:
- the BigQuery tile opens the form;
- the read mode is a radiogroup with exactly one checked option;
- switching to "A query" shows the Query field;
- a malformed key gets a 400 that is not echoed in the response or the inline alert.

The tile spacing specs pass at desktop and phone sizes. The shared Playwright MCP page was on another lane's port (5936) during this cycle, so I did not navigate it. The cycle-1 screenshots for both themes and all breakpoints still apply: the only visual change is the toggle, which is now the shared component.

### Overall: PASS

### Non-blocking Suggestions
These are carried over from evaluation-1 and are unchanged.
- Test connection on a request the server refuses with a 400 shows "The connection test could not run. Try again." (shared affordance, same for SQL). Follow-up candidate (MINOR).
- At 1440, the action-row labels wrap when the Test-connection error appears. This is inherited from SqlTab. Follow-up candidate (MINOR).
- `createBigQuerySource` drops `fetchError`, as `createSqlSource` does. A shared fix for both would be a follow-up.
- `BigQueryForm.css` duplicates the actions-group rules in `SqlTab.css`.
- A raw `<input type="file">` is used where `shared/ui/FileField` exists. `FormField` could be used for the field rows.
- The mutation evidence files do not record their diffs.
- The MCP tool declares its input shape twice.
