## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `04d268118b6952675f0435dac203283e6026d036`. The review base was resolved live as `aa05383c4`; the cycle-2 delta reviewed is `0f0f66e41..04d268118`.

### Fresh gate evidence

- **Backend:** I re-ran the full `sbt -J-Xmx3g testFull` as 10 weighted shards with the lane DB exported. Cycle 2 changed the engine, a model type and a protocol type, so this touches everything. Every shard exited 0, and each one's `hel1468-guard` reported `failed=0 aborted=0 unreadable=0`.
  - Suites completed across the shards: 19+89+94+94+95+96+96+96+96+95 = 870. That equals the 870 `*Spec.scala` files; the new RowCapReadPathsSpec ran in shard 9.
  - Shard 5 was first killed by my own 190 s wrapper timeout; it needs 199 s. I re-ran it alone and it passed: 96 suites, 2018 tests.
  - Logs: `/home/matt/Development/helio/.concertino/scratch/HEL-1012/eval2/shard*.log`.
- **Root gates:** lint exit 0, `format:check` clean, `check:schemas` in sync (the assistant tool text with interpolated ceilings still matches 14 surfaces), `check:scala-quality` clean, `check:openspec` clean. No helio-mcp, frontend or schema file changed in cycle 2.
- **Cycle-1 mutations re-applied:** I re-applied the four cycle-1 surviving mutations, one at a time, in a throwaway detached worktree at 04d268118 (since removed). Each is now killed by RowCapReadPathsSpec:

| Mutation | RowCapReadPathsSpec result |
| --- | --- |
| A. `fetchExtract` reads at the default limit with no permit | 3 red: opted-in 9 MiB preview, busy-while-held, and the ACQUIRED/request/EXTRACT/RELEASED order |
| B. `inferSchema` reads at the default limit | 1 red: connectorId infer |
| C. `inferSchemaForConnector` reads at the default limit | 1 red: inline-root dry run |
| D. `RestEphemeral` drops `maxResponseBytes` | 2 red: bare-url infer/test, and busy |

### Phase 1: Spec Review — FAIL

- **Cycle-1 change request 1 (preview, connectorId create/infer/test, bare-url infer/test):** resolved, and verified by mutations A-D above.
- **The non-blocking items from cycle 1 are addressed:**
  - `rowCap` is now required on `TruncatedRead` and `TruncatedReadResponse`. Every constructor passes it; the two notice tests in PipelineRunServiceSpec pass `DefaultRowCap` explicitly.
  - A stored `maxResponseBytes` now fails the run through `SourceReadLimits.readLimits` with a message naming the source and the ceiling, tested in RowCapRunSpec.
  - `isLimitError` now matches only the two constant messages.
  - The assistant tool text interpolates the ceilings.
  - The Sleeper spec scenario is now tested literally: `rowCap` 25000 with the body limit at the ceiling reads 11,000 rows, untruncated.
- **Remaining issue (declared by the executor):** the propose-time dry run of a bare-url inline root is still untested on the per-source body limit. `PipelineProposalAnalyze.scala:333` builds its own `EphemeralRestConfig`, separately from the now-tested `RestEphemeral.from`, and its `maxResponseBytes` comes from `validateLimits(...).toOption.flatMap(_._2)`.
  - The executor argues that "the validator is covered". That is true, but the validator is not what is at risk. The risk is the plumbing of the validated value into this hand-built config, and replacing it with `None` would survive every test.
  - This is the read path that an agent-built lookup source, the ticket's motivating case, takes at propose time.
  - Design D2 and D10 list proposal analyze among the paths, and the spec (source-read-limits, lines 57-60) requires the limit at every read path.

The original six ACs and the AC verification in evaluation-1.md still hold. This cycle changed none of the run, validation or reporting behaviour beyond what is listed above.

### Phase 2: Code Review — FAIL

- **Dead code:** `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala:3` still has `import com.helio.domain.engine.SourceReadLimits`, but it is no longer used. Its only use was the `rowCap` default that cycle 2 removed (`git grep SourceReadLimits` on the file matches only the import). The import also adds an unneeded `domain.model -> domain.engine` dependency. It does not fail compilation, because the build sets no `-Wunused`, so no gate catches it. This change caused it, so per the fix-in-the-causing-PR rule it belongs in this PR.
- **File-size rule:** compliant.
  - `AssistantProposalToolSchemas` stays at 655 (one blank line removed).
  - `PipelineProtocol` went from 452 to 451; `InProcessPipelineEngine` stays at 1010; `AssertionResult` stays at 75.
  - `SourceReadLimits` grew from 88 to 102 and `PagingRunHarness` from 237 to 242.
  - New `RowCapReadPathsSpec` is 102 lines.
- **Error handling:** the new `readLimits` check runs before the driver and reports the error curated as a `SourceReadLimitException`. The driver's own `bodyLimit` check stays as a backstop. Good.
- **Tests meaningful:** the new tests are good, as mutations A-D show. The one gap is the analyze path above.

### Phase 3: UI Review — PASS

Cycle 2 changed no UI-affecting file (no `frontend/**`, `schemas/**`, `openspec/specs/**` or `ApiRoutes.scala`). The cycle-1 live UI and API checks in evaluation-1.md still apply, and no servers were started this cycle.

### Overall: FAIL

### Change Requests

1. **Remove the unused import.** Delete `import com.helio.domain.engine.SourceReadLimits` (and the blank line after it) from `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala:3`.
2. **Cover the propose-time bare-url root's body limit (`PipelineProposalAnalyze.scala:326-334`).** Do one of the following, and record the result as `evidence/mutation-M14i.txt`:
   - (a) Add a test that drives the inline-root analyze of a bare-url REST root with `maxResponseBytes` 10 MiB against the 9 MiB stub (for example through the `PagingRunHarness` stub server). It must read the body when opted in and refuse it at the default. Show it turning red under `maxResponseBytes = None` at line 333.
   - (b) Replace the hand-built `EphemeralRestConfig` with one shared builder that `RowCapReadPathsSpec` already exercises, so the same mutation turns an existing test red.
     - For example, extract the config-building half of `RestEphemeral.from` (everything except `rejectBodyOnSafeMethod`), widen its visibility to `private[services]`, and call it from both places.
     - Do not add `rejectBodyOnSafeMethod` to the analyze path. That would be a behaviour change outside the scope of this ticket.
     - This also removes the duplicated builder and the silent `.toOption`.

### Non-blocking Suggestions

- The helio-mcp run-record `rowCap?` stays optional because `runPipelineTruncation.test.ts:106` constructs a read without it. That is acceptable: the wire always carries it and the seam fixture pins it. Making it required, and adding the field to that one test fixture, would mirror the contract exactly.
- When the full suite is run in 10 shards, shard 5 takes about 200 s. Any wrapper timeout needs headroom above that.
