## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `96a5835647f70e43610f954297d367e1327f45fa`. The base was resolved live with `resolve-review-base.sh` as `aa05383c4`. The branch has 8 commits beyond it. Cycle 4 (`96a583564`) changes three main-code files (`SourceSampleService`, `RestEphemeral`, `PipelineProposalAnalyze`), adds one spec (`RowCapCreateAndSampleSpec`) and updates the change artifacts.

Scratch logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-1012/skeptic-final2/`.

### What I verified (with evidence)

**Fresh backend tests on the touched packages and everything they reach.** I ran these myself, with `-J-Xmx3g`, `nice -n 19` and the lane DB exported:

| Shard | Packages | Suites | Tests | Result |
| --- | --- | --- | --- | --- |
| A (`shardA.out`) | `services.sources.*`, `domain.connectors.*`, `domain.engine.*`, `api.protocols.*`, `services.proposals.*`, `api.routes.proposals.*`, `api.routes.sources.*`, plus RowCapRunSpec, PipelineRunServiceSpec and `pipelines.*Proposal*` | 208 | 4190 passed, 0 failed | `hel1468-guard failed=0 aborted=0 unreadable=0`, exit 0 |
| B (`shardB.out`) | `services.pipelines.*` | 120 | 951 passed, 0 failed | guard clean, exit 0 |
| C (`shardC.out`) | `api.routes.pipelines.*`, `api.routes.assistant.*`, `services.assistant.*` | 109 | 1312 passed, 0 failed | guard clean, exit 0 |

- The only cancellations were the `HELIO_MEASURE`-gated report-only perf tests.
- Shard A includes all 11 HEL-1012 specs (RowCapRun, RowCapReadPaths, RowCapWritePaths, RowCapSeam, SqlSourceRowCap, SourceReadLimits, JsonValueScan, LargeReadGate, LargeReadHeap, RowCapCreateAndSample) plus the existing SourceSampleServiceSpec. All 7 RowCapCreateAndSampleSpec tests ran and passed.
- I also ran `check:scala-quality` (clean, exit 0) and `check:openspec` (clean, exit 0).

**Prior CR1 (the sample route swallowed limit errors): fixed, not reworded.**
- `SourceSampleService.scala:148` now has `case e: SourceReadLimitException => Left(ServiceError.BadGateway(e.getMessage))`. It sits before the exact-class `IllegalArgumentException` case.
- The new tests call the real `SourceSampleService.sample` with the real driver and a 1-permit gate. They cover three refusals: the over-budget dense body ("too many JSON values" plus the source name), busy while the permit is held ("Server busy with other large REST reads"), and a stored `rowCap` of 25001 (source name plus "25000").
- **My own mutation MX1 (`mx1.out`):** I deleted the case and its import outright. This is different from the executor's M15, which swapped in `EOFException`. All 3 new tests went red with `"Failed to read source" did not include ...`, and 17 others stayed green.
- I grepped for other swallowing sites. `classOf[IllegalArgumentException]` appears only in `SourceSampleService`. Step and Output previews (`PipelineRunPreview`) go through `PipelineRunSupport.executionFailureError`, which already maps `SourceReadLimitException` to a curated 422.

**Prior CR2 (an accepted limit could be silently dropped at create): fixed.**
- **Executor's M16a, reproduced in effect:** the bare-url plan test asserts `plan.config.rowCap == Some(2000)` and `maxResponseBytes == Some(10 MiB)`. That is exactly the `SourceService.scala:176` line the prior round mutated.
- **My MX2 (`mx2.out`):** I set the connectorId `toDomain` result to `rowCap = None` (`SourceConfigPayloads.scala:194`). Two tests went red: "store both through a connectorId create and read them back" (`None was not equal to Some(2000)`) and the stored-rowCap sample test.
- **My MX3 (`mx3.out`):** I dropped the validated SQL cap in `toDomainChecked` (`SourceConfigPayloads.scala:80`). The SQL create test went red (`None was not equal to Some(2500)`).
- The connectorId and SQL tests round-trip through `createRest` / `createSql` and `dataSourceRepo.findByIdInternal`. That proves the persisted value, not just the plan.

**Prior CR3 (the propose-time body limit could be lost at the call site): closed structurally.**
- `RestEphemeral.build(payload)` now derives `maxResponseBytes` itself through `validateLimits`, so no call site restates it.
- `PipelineProposalAnalyze.scala:326` just calls `build`. `ProposalRestApiConfig.toRestApiConfigPayload` maps `rowCap` and `maxResponseBytes` (`PipelineProposalProtocol.scala:113-114`). A drop there would also blind `ProposalRateLimit.problem`, which RowCapWritePathsSpec's proposal-rejection test covers.
- **My MX4 (`mx4.out`):** I set `build`'s `maxResponseBytes` to `None`. Two RowCapReadPathsSpec tests went red: the opted-in admit test and busy while held. That matches the executor's M17.
- The `.toOption` in `build` cannot hide an invalid value. `from` runs `validateTuning` first, and the analyze path runs `ProposalRateLimit.problem` first (`PipelineProposalAnalyze.scala:303`).

**Prior CR4 (stale size table): fixed.**
- I recomputed with `wc -l`. RestEphemeral is 25→29, PipelineProposalAnalyze 365→357, AssertionResult 73→73, RowCapRunSpec is new at 202, SourceSampleService 180→183 and RowCapCreateAndSampleSpec is new at 90. All match `files-modified.md`.
- **Fix-in-PR rule:** no file that started over 400 lines grew. My recomputed list against base: AssistantProposalToolSchemas 655→655, PipelineProtocol 452→451, DataSourceProtocol 833→653, engine 1015→1010, model 1003→918, PipelineProposalService 711→711, SourceService 529→511, and the two big specs unchanged.

**The whole change against the ACs, re-traced at HEAD:**
- **AC1 (a run over 1000 rows):** `InProcessPipelineEngine.withRowCap` resolves `SourceReadLimits.readLimits(ds)` and passes `cap` to `connector.fetch` and `SqlConnectorDriver.fetchPooled`. RowCapRunSpec (1,500 rows at `rowCap: 2000`, unpaged and paged) and SqlSourceRowCapSpec passed in shard A.
- **AC2 (exactly 1000 with no override):** `SourceReadLimits.rowCap` falls back to `DefaultRowCap = 1000`. RowCapRunSpec R2 passed.
- **AC3 (a loud 400, never clamped):** `validatedRowCap` / `validatedMaxResponseBytes` check the type and then the range, and return a `Left` naming the field and the range. A stored value out of range fails the read with a curated message naming the source (`readLimits`), and is never clamped. RowCapWritePathsSpec passed, and the stored-25001 sample test also exercises this.
- **AC4 (`truncatedReads` carries the effective cap, live and persisted):** `SourceReadStats.rowCap` is filled from `cap` on both REST and SQL reads, and `TruncatedRead(..., stats.rowCap)` records it. RowCapRunSpec R4 and RowCapSeamSpec passed, and the fixture `shared-test-fixtures/row-cap/run-history-row-cap.json` is present.
- **AC5 (a mutation-proven red arm):** in this round MX1-MX4 all went red. Round 1's M1 reproduction showed 5 RowCapRunSpec tests red.
- **AC6 (no new 1000 literal):** I diffed `git grep -nw 1000 backend/src/main/scala` between base and HEAD. The only change is that the `MaxRunRows = 1000` definition and comment moved to `SourceReadLimits.DefaultRowCap`, plus two comment rewordings. `SourceSampleService.SampleMax = 1000` is pre-existing and unchanged, and is the sample's own response bound.

**Owner rulings:**
- **rowCap range:** 1..25,000 (`RowCapCeiling`).
- **Body limit:** a 16 MiB ceiling (`MaxResponseBytesCeiling`). The 8 MiB default is unchanged; without an override, `bodyLimit` uses `systemDefault`.
- **Value budget:** applies only on opt-in, with `MaxJsonValues = 750000` and 1 permit. Both were measured in round 1 and are unchanged in this cycle.
- **Create-time only:** no update route was added.

**UI:** there is no `frontend/**` change, so there was no visual review and I started no servers. No screenshot or mtime evidence was involved.

### Verdict: CONFIRM

### Non-blocking notes

- **The bare-url REST create is asserted at the plan level, not after `createRest`'s implicit-connector branch.** That branch does `planned.copy(connectorId = ...)`, which preserves both fields, and it persists through the same `createRestWithConfig` as the connectorId test. Only a mutation in that copy itself would escape the test.
- **Status codes for limit refusals differ by route.** The sample route answers 502, while run and step preview answer 422. Both carry the curated message. Consider aligning them, or a 503 for busy, in a follow-up.
- **The pre-existing unscanned 8 MiB dense exposure is out of scope by owner ruling.** Confirm the follow-up is filed.
