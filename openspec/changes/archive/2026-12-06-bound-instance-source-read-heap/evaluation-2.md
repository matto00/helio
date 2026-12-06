## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD 8f7f813871d99df1cb6b34242154646cad90a5aa against base 9004b57f4b12d9a83744a71c47d49498ebb20d67 (resolved live), focusing on the cycle-2 diff
54192197f..8f7f81387. Backend only, no `frontend/**` change.

Gates I ran (lane DB, `nice -n 19 sbt -J-Xmx3g`, sequential shards; logs in `/home/matt/Development/helio/.concertino/scratch/HEL-1987/eval2/`):

| Shard | Passed | Failed |
|---|---:|---:|
| `SourceRows*` + read-limit suites + `*DraftPreview*` + `SourceRowsSampleBusySpec` | 359 | 0 |
| `domain.connectors.*` | 1018 | 0 |
| **`domain.engine.* + domain.steps.* + domain.model.*`** | 2882 | **2** |
| `services.pipelines.*` | 982 | 0 |
| `services.sources.* + patchsets + SourceRowsRefusalSpec` | 937 | 0 |
| `api.routes.sources.*` | 243 | 0 |
| `api.routes.pipelines.*` | 1141 | 0 |

The two failures are both in `SourceRowsGroupAllotmentSpec`, the new D4a regression spec for workload (c). Log: `eval2/shard3.log` lines 1156-1164.
- `- should be admitted whole, never refused busy, with the roots in the order rest1, sql1, rest2, sql2 *** FAILED ***`: `refused on an idle
  pool: Source "rest2": Server busy holding other source reads' rows ...`.
- `- should be admitted whole five times in a row *** FAILED *** repetition 1: false was not equal to true`.

The same spec passed in shard 1 a few minutes earlier, so the failure depends on timing. See Phase 2 item 1.

### Phase 1: Spec Review — FAIL
Issues:
1. **Workload (c) can still be refused busy on an idle pool**, which is the cycle-1 item 1 defect class. My gate run reproduced it (above),
   and Phase 2 item 1 gives the mechanism. The 5/5 end-to-end results in measurements.md are real, but they come from one favourable timing
   order. They do not show that (c) "keeps working" (AC 4, spec scenario "Realistic concurrent workloads keep working", D12.1).
2. **design.md D4a does not describe the code.** D4a says "The SQL and REST roots then open in root position order", and the `RowsHold`
   scaladoc (SourceRowsPool.scala, the "A GROUP ..." paragraph) says "(root position order)". The code starts roots largest claim first
   (`InProcessExecutionBackend.scala`, `remoteRoots ... sortBy (-rootClaim, i)`). The deviation is recorded only in measurements.md. D4a is the
   executor's own decision, not an owner ruling, so changing the order is within its authority. But the design must state what was built.
3. **The in-unit wait has no bound on a request-bound route, and nothing states it.** D4a: "Waiting inside the unit does not count against the
   claim deadline." The spec requirement says "A load awaited by an HTTP request SHALL wait less than the server's request timeout, so its
   busy refusal reaches the client."
   Inside a capped group, a root now waits for a sibling root to finish. That can be up to the sibling's 30 s SQL deadline or the 120 s REST
   paging budget, with no busy refusal. A synchronous run whose roots used to run concurrently now partly runs them one after another. With a
   slow first root it can pass Pekko's 20 s request timeout and get the generic 503 the spec exists to prevent. Only capped groups are
   affected (roots claiming more than 352 MB in total, such as two 25,000-row SQL roots), but that is exactly the (c) class. It is not among
   the four owner-accepted modes (D12.5), and neither the spec nor measurements.md names it.
4. **D12.1 is no longer verbatim.** The ruling was "keeps realistic workload (c), about 345 MB claimed, working". The executor rewrote it inline
   to "...its roots claim 462 MB ... the figure 'about 345 MB claimed' was the real estimate, corrected here after evaluation-1 ...".
   - The substance is faithful: 345 MB is the real in-flight sum (112.3 + 32 + 112.3 + 32 + 2 x 28 = 344.6), and pool = 352 MB with option B
     is unchanged.
   - But a recorded owner ruling was edited in place, so what the owner said can no longer be told apart from the executor's reading of it.
   - Its new claim "keeps realistic workload (c) working ... measured end to end" is contradicted by item 1.
5. **tasks.md marks 2.6 `[x]` but the task is not done**, which the done report admits. Not written: a REST sample, a dry run, a step preview,
   SQL refresh/preview/infer, and a real run's errorLog. My judgement on the substance:
   - The engine-path and classification coverage is acceptable. A dry run and a step preview fail with the same
     `SourceReadLimitException(busy = true)` that HEL-1964's existing route specs already map to 503. The busy string is pinned in
     `isBusyError` (`SourceRowsRefusalSpec`, mutation M4).
   - I do not require those routes as separate specs.
   - The task list must say what was not written.
6. Not blocking:
   - The SQL driver's direct callers (refresh/preview/infer) still construct their unit on `SourceRowsPool.shared`, a second hard-coded pool
     site at `SqlConnectorDriver.runGuarded`. In production both are the shared pool, so behaviour is the same. Only testability is lost.
     Acceptable if stated.
   - PDF: the pre-load estimate is 10-50x low, and the extracted text is in heap before it is charged. D12.3 asked only that the mapping be
     stated and measured, and it now is, with PDFBox fixtures. It is honestly named as a residual in measurements.md. It belongs in D8's
     residual list and the PR body as an unbounded-per-instance item (concurrent PDF extractions are not priced until after extraction).
     Recommend a follow-up triage. Not a cycle-2 blocker.
   - (f) and (g) at 4 concurrent reads instead of 9 and 5: acceptable under the binding 4-read machine cap (C4), and stated.

Cycle-1 items resolved:
- Draft preview refusal restored. `sourceLoaderReplaced`: the walk keeps a transform's `loadSource`. `SourceRowsDraftRefusalSpec` is red
  under mutation D1. `RunLimits.contextTransform` uses `copy`, so the reference is unchanged and the node loader still applies to runs.
- Dead test code removed.
- PDF literal replaced with `csvClaimBytes`.
- Text and PDF measured.
- Real-bound sample route cases (CSV, dataset, SQL; and a bound server answering 503 + `Retry-After: 10` before 20 s), red under S1.
- Two-join shared-deadline spec, red under J1.
- Remaining 4.2 mutations P1/R1/F1/G1 recorded.
- Injectable engine/sample pool.

C1 still holds for pool acquisitions: the only waiting pool acquisition is the unit's claim while it holds nothing, the in-unit wait is not a
pool acquisition, and growth is `tryGrow`. C2 values are unchanged.

### Phase 2: Code Review — FAIL
Issues:
1. **D4a allotment race (reproduced red).** In `RowsHold` (SourceRowsPool.scala), a queued root starts when
   `canStart(startMin) = running == 0 || free >= startMin`. `startMin` is only one 4 MiB chunk, `+ reserve` for SQL
   (`SourceReadLimits.SourceRowsStartChunkBytes`). The root then takes `min(want, free)`.
   Workload (c), largest first:
   - sql1 takes 192 MB and sql2 takes the remaining 160 MB. rest1 and rest2 queue.
   - If **sql2** settles first (its surplus is only 160 - 112 = 48 MB), drain gives rest1 40 MB and rest2 the leftover 8 MB, because
     8 MB >= 4 MiB.
   - rest2's first charge (about 28 MB) then needs 20 MB more. The group's free share is 0, and `pool.tryGrow` fails because the group holds
     the whole pool. Result: an immediate busy refusal on an idle pool.

   Whether sql1 or sql2 finishes first is scheduling, so the spec passes or fails on timing. That is exactly what the shard 3 run hit
   ("Source "rest2": Server busy ..."). Real workloads hit it whenever the smaller-allotted large root finishes before its larger sibling and
   the REST root's first page arrives before the larger sibling settles.

   The fix must make a queued root start only with a share that covers its expected need. For example:
   - its claim (or its fitted peak) rather than a 4 MiB chunk, starting with less only when nothing else is running; or
   - a deterministic up-front split of the group claim.

   Prove it with a spec that forces the bad completion order, rather than relying on the thread scheduler.
2. **Spec relies on timing.** `SourceRowsGroupAllotmentSpec` gives sql1 and sql2 identical 600 ms sleeps, so the dangerous order (sql2 first)
   happens only by scheduler chance. That is why the executor saw it green, and why it is now intermittently red in the full engine shard. The
   spec should control completion order explicitly, for example with latches: one case where the root with the smaller share finishes first,
   and one where the larger finishes first.
3. Not blocking: `RowsHold` now carries both the claim ledger and a ticket scheduler, 64 lines added. Still under budget (SourceRowsPool.scala
   is about 220 lines).

### Phase 3: UI Review — N/A
No UI-affecting file changed.

### Overall: FAIL

### Change Requests
1. **Fix the D4a allotment race** (Phase 2 item 1). In `RowsHold.canStart`/`openWhenReady`/`drain`, a queued root in a group must not start
   with a share smaller than its expected need while siblings are still running. The suggested rule: start when `free >= its claim` (or its
   start need sized from its claim), or when `running == 0`. If a different rule is chosen, show why it cannot leave a later root with a
   fragment.
   - Add deterministic cases to `SourceRowsGroupAllotmentSpec` with latch-controlled completion order (sql2 first, sql1 first, a REST root
     finishing before both).
   - Each must be red on the current code; record the red run as evidence.
   - Re-run the (c) end-to-end measurement afterwards, adding a case where the REST upstream is faster than the SQL reads.
2. **Bound or state the in-unit wait** (Phase 1 item 3). Either:
   - (a) bound a queued root's in-unit wait by the unit's `ClaimBudget` (`budget.remaining()`), refusing busy with `SourceRowsBusyMessage`
     when it passes, so a request-bound run still answers 503 + `Retry-After` before Pekko's 20 s; or
   - (b) keep it unbounded, name it as a new failure mode in design D4a/D9, spec.md and measurements.md (a request-bound run whose capped
     group serialises its roots can pass the 20 s request timeout), and have the orchestrator put it to the owner before shipping.

   Option (a) keeps the spec as written and is recommended.
3. **Update design.md D4a and the `RowsHold` scaladoc** so they describe the start order actually built (largest claim first, ties by
   position) and the start rule after CR 1. Remove "root position order" from both.
4. **Restore D12.1 to the owner's words verbatim.** Put the correction in a separate, clearly marked note under D12 (for example "Executor
   note, cycle 2: ..."): 462 MB uncapped claim, 345 MB = the real in-flight sum, and the end-to-end result after CR 1.
5. **Make tasks.md 2.6 accurate.** Leave it unchecked, or annotate it, listing the route cases not written as separate specs (REST sample, dry
   run, step preview, SQL refresh/preview/infer, real-run errorLog) and the coverage that stands in for them. State in the PR that the SQL
   driver's direct callers keep `SourceRowsPool.shared`.

### Non-blocking Suggestions
- Add the PDF pre-charge extraction window to D8's residual list and the PR body, and raise it for follow-up triage: concurrent PDF
  extractions are unpriced until the true-up.
- Pass the pool into `SqlConnectorDriver.runGuarded`'s standalone unit, as the engine and sample now do, so refresh/preview/infer become
  testable against a held-full pool.
- The rest of `testFull` (other `api.*` / `services.*` packages) has still not been run by any gate in this run.
