## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `672259e636ee0298aee90641db87c6eb92cc98c5`. The base was resolved live with `resolve-review-base.sh`: `aa05383c4`. The branch has 7 commits beyond it, not the 5 in the brief.

### What I verified (with evidence)

**Fresh test run.** I ran the eight HEL-1012 specs myself: RowCapRunSpec, RowCapReadPathsSpec, RowCapWritePathsSpec, RowCapSeamSpec, SqlSourceRowCapSpec, SourceReadLimitsSpec, JsonValueScanSpec and LargeReadGateSpec.
- Result: 8 suites, 55 tests, 0 failed, exit 0.
- Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1012/skeptic-final/new-specs.out`.

**AC1: a run over 1000 rows.**
- RowCapRunSpec R1 seeds `rowCap: 2000` over 1,500 rows and gets 1500 rows with no truncation. The paged variant does the same.
- The engine path is `InProcessPipelineEngine` `withRowCap(r) { cap => connector.fetch(r.config, cap, ...)`.
- I reproduced M1 in a throwaway worktree by passing `SourceReadLimits.DefaultRowCap` instead of `cap`. Five RowCapRunSpec tests went red: R1, R1 paged, R4, R6/M11 order and the Sleeper scenario. Log: `.../skeptic-final/m1.out`.
- The red arm is real and reachable. This also covers AC5.

**AC2: exactly 1000 with no override.** R2 uses 1,001 rows and gets 1000, truncated, `rowCap 1000`. `SourceReadLimits.rowCap` falls back to `DefaultRowCap`.

**AC3: a loud 400 that never clamps.**
- The validators are `SourceReadLimits.validatedRowCap` and `validatedMaxResponseBytes`. They parse the type and then check the range, with no clamping anywhere.
- RowCapWritePathsSpec covers 0, 25001, `"2000"` and 2000.5 at REST create (connectorId and bare-url), SQL create, infer and test, REST infer and test, and the proposal root.
- I enumerated every `toDomain` / `toDomainChecked` / `toDomainStored` call site by grep. Only `DataSourceConfigCodec` uses the type-only stored decode.

**AC4: `truncatedReads` carries the effective cap, live and persisted.**
- The cap is carried by `TruncatedRead.rowCap` (required), `PipelineRunSupport` (live, and the persisted JSON `rowCap`) and `PipelineRunQueries` (legacy default `DefaultRowCap`).
- The notice is composed per read.
- R4 checks the primary read, the secondary read and the legacy entry.
- The seam fixture `shared-test-fixtures/row-cap/run-history-row-cap.json` carries `rowCap: 1200`.

**AC6: no new 1000 literal.**
- I diffed `grep -rnw 1000 backend/src/main/scala` between base and HEAD.
- The only changes: `val MaxRunRows = 1000` moved to `SourceReadLimits.DefaultRowCap = 1000`, one comment dropped, and one SampleMax comment reworded. There is no new literal.

**Measurements: MaxJsonValues = 750,000 and LargeReadPermits = 1.**
- I re-ran LargeReadHeapSpec once with `HELIO_HEAP_EVIDENCE_PATH` set. Output: `.../skeptic-final/heap-skeptic.txt`.
- Every shape reproduces within 0.3 MB of `evidence/large-read-heap-final.txt`: S1 82.4, S5e-budget 118.6, S7 121.8, S5a@8MiB 216.9 and S5b@8MiB 326.8.
- The over-budget 16 MiB shapes were refused unparsed (18.0 MB).
- The worst admitted in-permit read is 121.8 MB, under 192 MB, so floor(192/121.8) = 1 permit. The spec asserts `<= 192.0` itself.

**Artefact conclusion: accepted.**
- My fresh post-release figures are 1.6–4.7 MB for the dense 25k-row takes.
- `RestApiConnectorDriver.fetch` returns `all.take(maxRows)` out of the `limited` closure and keeps no other reference.
- No mtime-ordering evidence was involved.

**Fix-in-PR file-size rule.**
- I recomputed before/after `wc -l` for every changed file against `aa05383c4`.
- No file that started over 400 lines grew: DataSourceProtocol 833→653, model 1003→918, engine 1015→1010, SourceService 529→511, PipelineProtocol 452→451, and the rest unchanged.
- No file crossed 400 and no new file exceeds it. The largest is RestApiConnectorDriver at 395.
- The table in `files-modified.md` is slightly stale (RestEphemeral 26, PipelineProposalAnalyze 365, AssertionResult 75, RowCapRunSpec 185), but the rule holds.

**Failure messages and egress guard.**
- The guard order in `RestRequestIssuer.issueOutcome` is unchanged. Only the `toStrict` limit argument and the opt-in scan were added between `toStrict` and `parseJson`.
- A body over the default limit still yields the existing curated error through the same path.
- In my mutated run, 39 `services.sources.*` suites passed (445 tests) apart from the mutated line, and those include the HEL-1877, HEL-879 and HEL-1013 failure-message specs.
- The new `SourceReadLimitException` is surfaced curated on the run path: `PipelineRunSupport` and `PipelineRunTerminalWrites`.

**LargeReadGate.** I read it for races. The timer dequeues under the lock before it fails the waiter, and release hands a permit only to a waiter still queued. That gives exactly one release per acquire, with no thread parked.

**UI.** No `frontend/**` change, so there was no visual review and I started no servers.

### Verdict: REFUTE

### Change Requests

1. **The source sample route swallows every new curated limit error as "Failed to read source"** (spec divergence).
   - **Where:** `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala:148` recovers `case e: IllegalArgumentException if e.getClass == classOf[IllegalArgumentException]`.
   - **Why it fails:** `SourceReadLimitException`, new in this PR (`SourceReadLimits.scala`, `extends IllegalArgumentException`), is a subclass. It therefore falls through to `NonFatal` and becomes `BadGateway("Failed to read source")`.
   - **Probe:** a throwaway spec on PagingRunHarness, calling the real `SourceSampleService.sample` with the real driver and gate. Output in `.../skeptic-final/probe-sample.out`:
     ```
     PROBE dense opt-in sample => Left(BadGateway(Failed to read source))
     PROBE busy opt-in sample => Left(BadGateway(Failed to read source))
     PROBE stored rowCap 25001 sample => Left(BadGateway(Failed to read source))
     PROBE plain sample => Right(10)
     ```
   - **What it contradicts:**
     - The spec's own read-path list says limits apply at "run, create, infer, test, preview, sample".
     - The value-budget requirement says the read "SHALL fail ... naming the source and saying the response holds too many JSON values".
     - The busy requirement says it fails "with an error saying the server is busy".
     - The CLAUDE.md text this PR adds says "every read of that source fails naming the source and the ceiling".
   - **Why it matters:** the sample route feeds the pipeline editor's draft preview (HEL-1628). That is where a user opting a source in would first see a refusal, with no reason given and no "try again" for a transient busy.
   - **Fix:** add a `case e: SourceReadLimitException => Left(ServiceError.BadGateway(e.getMessage))` (or a 4xx/503 for busy, if preferred) before the exact-class case. Add a sample-route test for at least the over-budget and busy cases, and record a mutation that removes the case and shows the test red.

2. **An accepted `rowCap` / `maxResponseBytes` can be silently dropped on bare-url REST create, and no test notices** (spec: "SHALL NOT be ... silently dropped"; design D9 asked the seam to drive "source create with `rowCap`").
   - **Mutation:** in a throwaway worktree I changed `SourceService.scala:176` from `rowCap = rowCap,` to `rowCap = None,`.
   - **Result:** all of `com.helio.services.sources.*`, RowCapSeamSpec and RowCapRunSpec stayed green: 39 suites, 445 passed, 0 failed. Log: `.../skeptic-final/mcreate.out`.
   - **Why nothing catches it:** RowCapSeamSpec and RowCapRunSpec seed configs straight into the DB, and RowCapWritePathsSpec tests only rejections. So no test proves a valid value survives a create.
   - **Fix:** add a test that creates a REST source through `SourceService.createRest`, or better the real route, with valid `rowCap` and `maxResponseBytes`, on both the bare-url and connectorId branches, plus SQL `createSql`. It must assert that the stored or listed config carries both values. Record the mutation above as red.
   - **Optional, same change:** close the evaluator's residual at `PipelineProposalAnalyze.scala:327` the same way. Either let `RestEphemeral` derive the validated limit itself, or add one proposal-analyze test.
   - **My ruling on :327 alone:** acceptable as non-blocking. `ProposalRateLimit.problem` validates the limits at `:304` before this line, so `.toOption` cannot hide an invalid value. A `None` there would only make opted-in propose-time analysis use the default 8 MiB, an untested loss of a correct derivation and the same class of gap as CR2.

### Non-blocking notes

- `SourceService.previewRest` passes the value-budget message through without the source name (`forSource` is only applied in the engine). This is acceptable because preview is per source id, but it is inconsistent with the run path.
- `files-modified.md`'s size table has four stale rows, listed above. Refresh it when CR1 and CR2 land.
- The unscanned 8 MiB dense exposure (S5 at 8 MiB: 216.9 / 326.8 MB) is pre-existing and out of scope by owner ruling. Make sure the follow-up is actually filed.
