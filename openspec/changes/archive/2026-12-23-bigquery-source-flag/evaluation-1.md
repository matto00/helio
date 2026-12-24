## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: d473517c6dfc01cd66aea6bcb3bedc5d92bdb790, against live base 33b8fb18a42ce782f08d3cf7f3623eda7dee9ca6.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1-AC7 are each implemented. No migration is added. The flag is off for every tier, and with the default backend
  configuration `/me` answered `bigquerySource: false` for a free user and for an owner-tier user.
- Read paths: I listed them from the code. `new BigQueryConnectorDriver` occurs once in `backend/src/main`. Every public
  read method goes through `withReader`, and the gate there runs before `keySource()`. Preview, refresh, sample,
  joined sources and all runs use those methods with the source owner's id.
- C1 / D7: I read every changed existing test. Each change is set-up only, an exact new value, or the stricter
  `loaded_marker` wait. The extra set-up in `BigQueryStub`, `BigQueryReadSupport`, `BigQueryPagedStub`,
  `BigQueryReadTotalLimitSpec` and `BigQuerySameHashSpec` is only `ownerGate = flagOn`, which is D7 way 1. No assertion
  is loosened, removed or skipped.
- `openspec validate --strict` passes. Docs, skills, fixtures and spec deltas match the behaviour.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran on this commit:

| Gate | Result |
| --- | --- |
| `npm run lint`, `format:check`, frontend typecheck, frontend build | pass |
| `npm test` | root 141 suites / 1425 tests, frontend 1376 suites / 13771 tests, all pass |
| `check:schemas`, `scala-quality`, `openspec`, `e2e-types`, `helio-mcp-types`, `e2e-user-cleanup`, `migration-versions` | pass |
| `sbt testFull`, all 4 CI shards with CI's grouping (4 groups, 2 at once) | 14811 passed, 1 failed, 23 canceled |
| `DraftSaveRunSpec`, run alone afterwards | 3 of 3 pass |
| Playwright: hel527, hel564, hel2181, hel2216, hel2225, both hel2034 add-source specs, flags on for owner tier | 23 of 23 pass |

The one failure is `DraftSaveRunSpec` "answer 200 with started: false and retryAfterSeconds when the guard rejects the run,
and keep the save" (shard 1). It is on the driver's list of candidate flakes, and this branch changes no draft or
run-guard code.

**Red runs.** The saved outputs are real assertion failures, not compile errors: 17 and 2 backend, 9 frontend. Commit
265b1a8b1 says in its message that it used `-n`, and why.

**Mutations repeated.** I removed the driver gate and the create gate together and ran the four flag specs. 10 tests
failed: 5 in the driver spec, both run cases, the 422 route case, the 403 route case and the service create case. The
ungated run stored `overwritten` over `kept`, so the run tests do prove that rows are kept. I restored both files with
`git checkout`; the five specs then passed 23 of 23 and the tree was clean.

**`DataSourceRoutesRowsAppendSpec` "should apply display name overrides to the committed DataType".** This branch does not
make it more likely to fail in CI.

- Cause (from the executor's probe output): the create answers "Too many REST or BigQuery source reads ... (at most 4 at
  a time)". The per-user read slots are shared by the whole test JVM and were still held for the fixture user
  `a0000000-...-0001` when this spec started.
- "One JVM" is not accurate. A local run splits suites into 8 JVMs by name hash. `BigQueryFlagRoutesSpec` is in group 1
  and `DataSourceRoutesRowsAppendSpec` is in group 5, so they never share a JVM. The new spec also uses another user
  (`...00aa`), and its flag-off reads take no slot.
- The failure on the base commit is real (`probe-rowsappend-main.txt`: same test, `None was not equal to Some("Identifier")`).
- CI groups by measured weight. I recomputed the packing for base and branch: the spec is in shard 2, group 0, position 4
  both times, and `BigQueryFlagRoutesSpec` is in shard 0. In my shard 2 run with CI's grouping, the test passed.
- I did not find which earlier suite leaves the slots held. `SourceSameHashRequestRoutesSpec` ran before it in the same JVM
  and is my guess. Running it with `DataSourceRoutesImageRefreshDeleteSpec` and `DataSourceRoutesConnectionTestErrorsSpec`
  did not reproduce the failure, but the suite order was different there.

**The 23 canceled tests.** All 23 are opt-in heap, latency and timing measurements that cancel themselves when their
environment variable is unset (`HELIO_MEASURE`, `HELIO_LOGIN_TIMING`, `HELIO_*_HEAP_EVIDENCE_PATH`, `HELIO_SHA_EVIDENCE_PATH`,
`HELIO_SLEEPER_PATH` and similar). I got the same count of 23. None is a BigQuery or flag test, and none is new.

### Phase 3: UI Review — PASS
Issues: none.

Port 7684 was checked before each page. Dark and light, at 1440, 1100, 768 and 390 px. No sideways page scroll in any case.

- **Flag off, default backend, free user:** 7 tiles, no BigQuery. Create, infer and test answer `403 FEATURE_OFF`. An
  owner-tier user gets the same flags, brand list and refusals (checked over the API).
- **Flag on for owner (`e2e-backend.sh lane-start`):** the owner sees 10 tiles with BigQuery after Image; choosing it shows
  the BigQuery form with no "Preview schema" footer. A free user on the same backend sees 7 tiles.
- **Existing BigQuery source, flag off (a row inserted in the lane DB, no Google call):** it is listed and its detail page
  opens. Preview, refresh and sample answer `422` with "Google BigQuery is turned off for this account. The source and its
  data are kept." Config edit is `403`, rename `200`, delete `204`. "Refresh source" shows the message in the page's error
  banner, in both themes, desktop and phone.
- Browser errors were only the expected `422` and some `429` answers caused by my script's request rate.

Screenshots:
- `/home/matt/Development/helio/.concertino/runs/HEL-2252/evidence/.concertino/scratch/HEL-2252/eval/m1.png` (desktop picker)
- `/home/matt/Development/helio/.concertino/runs/HEL-2252/evidence/.concertino/scratch/HEL-2252/eval/m2.png` (phone picker, form, detail page)
- `/home/matt/Development/helio/.concertino/runs/HEL-2252/evidence/.concertino/scratch/HEL-2252/eval/m3.png` (desktop form and detail page, 768 px picker)

### Overall: PASS

### Non-blocking Suggestions
- `EngineSourceLoadOps.scala:143`: `withRowCap(b){ cap` lost the space it had before; restore it, so the line is not in the diff.
- `BigQueryFlagServiceSpec.scala` and `BigQueryFlagRunSpec.scala`: the `ExecutionContext` import is not used.
- `SourceBigQueryOps.scala:7-8`: the two new imports sit after `infrastructure`; move `domain.features` up next to the other `domain` imports.
- Follow-up candidate, MINOR (exists on main): `DataSourceRoutesRowsAppendSpec` fails when an earlier suite in the same JVM
  leaves read slots held for the shared fixture user. Find out whether it is only a test fixture or a slot that production
  code fails to release.
- `origin/main` has moved by one commit (4d3988e12, HEL-2251). Merge it before the final gate, as the driver brief asks.
