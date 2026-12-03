## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `672259e636ee0298aee90641db87c6eb92cc98c5`. The review base was resolved live as `aa05383c4`. The cycle-3 delta is `04d268118..672259e63`.

### Fresh gate evidence

- **Backend:** I ran the full `sbt -J-Xmx3g testFull` as 10 weighted shards with the lane DB exported.
  - Every shard exited 0, and `hel1468-guard` reported `failed=0 aborted=0 unreadable=0`.
  - 870 suites completed (19+89+94+94+95+96+96+96+96+95), which equals the 870 `*Spec.scala` files.
  - Shard 7 was first cut off by my own 190 s wrapper timeout (exit 124). I re-ran it alone with headroom and it passed in 161 s with 96 suites.
  - Logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-1012/eval3/`.
- **Root:**
  - Lint exited 0, `format:check` was clean, `check:helio-mcp-types` was clean, `check:schemas` was in sync, `check:scala-quality` was clean and `check:openspec` was clean.
  - Root jest, which includes helio-mcp, passed 109 suites and 1095 tests.

### Phase 1: Spec Review — PASS

I checked each claim the executor made.

**1. Unused import removed.**
- Confirmed. `AssertionResult.scala` no longer imports `SourceReadLimits`.

**2. Shared ephemeral builder.**
- `RestEphemeral.build` is now `private[services]`. Both `from` and `PipelineProposalAnalyze`'s bare-url root use it.
- `rejectBodyOnSafeMethod` stays only in `from`. The analyze path gains no new guard, so there is no behaviour change.
- I spot-checked M14i in a throwaway worktree, since removed. Setting `maxResponseBytes = None` in `build` turns 2 tests in RowCapReadPathsSpec red: the opted-in bare-url infer/test test and the busy-while-held test. This matches `evidence/mutation-M14i.txt`.

**3. helio-mcp `rowCap` is required.**
- `rowCap` is now required on `RunResultResponse.truncatedReads[]`, `RunTruncationRead` and `TruncatedRead`.
- In `runPipelineTruncation.test.ts`, `rowCap: 1000` was added to both the stub response and the `toEqual` expected literal. That is a type-and-fixture addition. Because `toEqual` now also requires the field to be relayed, the assertion is stricter, not weaker.
- No other assertion changed.

The six ticket ACs remain verified as recorded in evaluation-1.md and evaluation-2.md. No behaviour they depend on changed in this cycle.

### Phase 2: Code Review — PASS

- **DRY:** the duplicated `EphemeralRestConfig` construction is gone, and `PipelineProposalAnalyze` no longer imports `EphemeralRestConfig`.
- **File sizes:** `RestEphemeral` went from 26 to 29 lines, `PipelineProposalAnalyze` from 365 to 358 and `AssertionResult` from 75 to 73. No file over 400 lines grew.
- **No dead code:** I found none.

### Phase 3: UI Review — PASS

Cycle 3 changed no UI-affecting file (`frontend/**`, `schemas/**`, `openspec/specs/**`, `ApiRoutes.scala`). The live checks from cycle 1 still apply, and I started no servers this cycle.

### Overall: PASS

### Non-blocking Suggestions

- **Residual coverage gap: the analyze call site's own argument.** I checked this separately.
  - `PipelineProposalAnalyze.scala:327` still derives the value itself: `RestApiConfigPayload.validateLimits(restPayload).toOption.flatMap(_._2)`.
  - I replaced that argument with `None` and ran `com.helio.services.sources.*`, `com.helio.services.pipelines.*Proposal*`, `com.helio.api.routes.proposals.*` and `com.helio.services.proposals.*`. All 75 suites and 687 tests stayed green.
  - So the shared builder is covered, but this one-expression derivation is not.
  - My cycle-2 change request 2 option (b) said the shared builder would make "the same mutation turn an existing test red". That was imprecise: it holds for a mutation inside the builder, not for one at this argument. The executor did what option (b) asked.
  - The remaining risk is a single expression that re-reads an already-validated value, so I am not failing the final cycle on it.
  - Cheap closure for a follow-up: have `RestEphemeral` expose the validated-limit derivation (for example `build(payload)` reading `validateLimits` itself) so no call site restates it. Alternatively, add one proposal-analyze stub test.
- helio-mcp's `rowCap` is now required everywhere it is relayed. Nothing further is needed.
