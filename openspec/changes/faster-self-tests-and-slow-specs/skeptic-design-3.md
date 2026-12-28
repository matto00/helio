## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at ab6773942a1d55c746755f1d03b0dd453e2b42fd plus the uncommitted change folder. No suite was run; findings come from reading the files.

### What I verified (with evidence)

- **Earlier reports:** `prior-reports.sh` gave `READY count=2`; I read both in full.
- **D3 BigQueryReadHeap:** `BigQueryTypes.parseSchema` is recursive (`parseField` calls it for the sub-fields). `BigQueryReadHeapSpec` builds `nest(300)` down to `nest(0)`, so 301 levels is the right count, and 10,000 the right width. With "drops nested fields" the deep schema has 1 level, so the new always-run assertion is red. The row now keeps every build, `parseSchema` and `row` call.
- **D6:** the table names 16 classes, and all 16 exist under `backend/src/test`. Four carry "yes, relayed by the driver", twelve carry "asked". No row says "not needed" any more. "A class marked asked is kept until the yes arrives" and task 3.3 gate the twelve. All named move targets and "stays" specs exist.
- **D3, bodies read this round:** `DraftPreviewHeap`, `DefaultReadHeap`, `BigQueryReadHeap`, `RequestCpu`, `RestReadDeadline`, `WebhookAutoRunPileup`, `WebhookIngestCapacity`, the 408 test of `WebhookIngestBounds`, `DraftPreviewLimiterAuth`, `RestRowShapeCorners`, `AutoRunTwoInstanceDeadline`, and part of `OutputHistoryCostMeasurement`.
  - DraftPreviewHeap: every assertion works on one run per shape. The in-flight formula still needs a maximum over 64 MB and at most 96 MB.
  - RequestCpu: halving the limit on the fast path is stricter than today's rule, and a miss falls back to today's rule. The twin keeps three runs.
  - DefaultReadHeap: in CI today only the count and estimate assertions run. Choosing the worst page by estimate keeps them on a real page.
  - Pileup: all disturbance times (60, 240, 360) and the 20 s run length are multiples of 4, and 4 s is under the 5 s debounce.
  - Webhook 408: the Capacity spec uses the same `BodyReadDeadline`, which is a constant, so the fault at line 32 reaches the moved check.
  - RestReadDeadline: six cases per stall kind plus one group of four; each case has its own server and fixture.
  - AutoRunTwoInstance: the plan names the tick interference and has a fallback.
- **D7:** eslint ignores `openspec/**`. `check-tokens` and `check-dependabot-groups` name `openspec` only in comments and messages, and `check-e2e-evidence-paths` scans e2e source. The always-run four are right; task 5.1 confirms it by measurement.
- **Artifacts:** `openspec validate --strict` says valid; the hygiene and spec-structure checks pass.
- **D1, D2, D4, D5:** unchanged in substance since round 2. I rely on the code reading recorded in rounds 1 and 2 for these.

### Stated selection criterion

"Rule for every item: the same faults are still caught. Each item needs a deliberate fault that is red."

For D6: "Criterion for a further yes per class: it asserts that a user's stored rows or settings survive or are deleted, or it is about sign-in, access (RLS included) or a security setting."

### Prior change requests

- skeptic-design-1.md #1: "**D7: `git commit --amend` skips the code checks for a commit that holds code.**" — RESOLVED (D7 "Amend: ... Accepted" with its reason; AC 7; spec scenario "Amend with a report"; Risks; task 5.2)
- skeptic-design-1.md #2, four arguments:
  - "State the criterion" — RESOLVED (D6, first paragraph)
  - "apply it to all 16 classes in a table, and add every match to the pending owner question" — RESOLVED (all 16 are in the table and every match is "asked" or has a yes; see note 1 on the question itself)
  - V148, V106, DatasetRowsReader and V123 "do too" — RESOLVED (all "asked", and named in the second `escalation.raised`)
  - "If the ticket's general "owner approved" is held to cover them, write that down" — RESOLVED (does not apply: the plan asks class by class)
- skeptic-design-1.md #3, two arguments:
  - "Move the check to a spec at the current schema and show it red with a temporary migration, or name the test that catches it." — RESOLVED (D6 table, V94 row; task 3.1)
  - "Also state that `V94OutputsMigrationDataAndRlsSpec` and `V94OutputsMigrationTrunkOrderSpec` stay" — RESOLVED (D6, below the table)
- skeptic-design-1.md #4, two arguments:
  - "Skip only the garbage collection, the sampler and the readings without the flag; keep the build and parse calls with their assertions." — RESOLVED (D3 row)
  - "Their fault must include one in `parseSchema`, not only `BigQueryRowEstimate:24`" — RESOLVED (named fault, and the new 301-level assertion is red on it)
- skeptic-design-1.md #5: "**D3 RequestCpu: the fast path is undefined for `excessBelowHashedMap`, and one reading of it is looser.**" — RESOLVED (three twins, minimum of each, own fault through `WideRowRunSameHashSpec` R1, "9 users")
- skeptic-design-1.md #6: "**D3 shared "start together" helper: its contract is missing, and the per-row fault does not cover it.**" — RESOLVED (D3 "Contract" and the helper's own spec; task 2.2)
- skeptic-design-2.md #1: "**D6: the table marks classes as "not needed" that meet the plan's own criterion.** ... Fix: mark all four "asked" and add them to the owner question that is still open." — RESOLVED in the plan (first D6 row marks V96, V114, SoftenAppearancePresets and PipelineOnlyPanelBinding "asked"; they stay without a yes). Sending the question is an orchestrator step, see note 1.
- skeptic-design-2.md #2: "**D3 BigQueryReadHeap: the named fault "`parseSchema` drops nested fields" stays green on the planned test.** ... Fix: add cheap assertions that always run (10,000 fields for the wide schema; 301 levels for the deep one ...), and keep the named fault." — RESOLVED (D3 row states both assertions and keeps the fault)

### Criterion drift

Unchanged, for the plan and for D6.

### Verdict: CONFIRM

The plan keeps the same faults caught. Where a repeat is cut, it names a fault that must be red on the shortened test, and it returns a weaker or flaky test to its old form.

### Non-blocking notes

1. `events.jsonl` holds two `escalation.raised` and no `escalation.answered`. The second question lists eight classes, so V96, V114, SoftenAppearancePresets and PipelineOnlyPanelBinding are called "asked" but no recorded question names them yet. Before task 3.2 removes the first four classes, record the owner's answer. Before task 3.3, ask about the four new ones. The final gate should refuse any removed class without a recorded yes.
2. DraftPreviewHeap: a single run can read low. The red run should use a fault that a single run shows, and the evidence should list the single-run peaks beside the old three-run maxima, to show that 86 MB leaves enough room.
3. BigQueryReadHeap has no expected "after" time (`23->?`). Fill it in the timing table.
