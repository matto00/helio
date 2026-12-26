## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). Everything below comes from reading code and tracing the
planned rules against it. I ran no jest probe and started no server. `openspec validate --strict` passes.

### What I verified (with evidence)

- **G1-G5 match the code**: `pipelineRunFanout.ts` (`connect`, `reconcile`), `useRefreshQueue.ts` (`refresh`),
  `PipelineRunRegistry.scala:112-136`, `RunSucceededWritesChain.scala` (`materializedWrites` and `updateRun` both start eagerly).
- **D0**: `gatedWrites` already waits for the fold and then `updateRun`; the chain awaits both. The only writer of a real run's
  `succeeded` record that I found is `RunSucceededWritesChain.scala:230`.
- **D1**: every discarded answer is followed by a newer read, and an answer during the backoff still belongs to the newest connect.
  One `runs/latest` and one `run-events` per connect, as today.
- **D3 `announce`**: one place checks the announced set, so no path announces one run id twice. Held runs are read before the
  invalidation. The equal-card skip now also covers the live path.
- **D4 "learned later"**: a re-read starts after its run was learned, so the same run cannot make the card behind again. No loop. Two
  overlapping runs that swap the last succeeded run cost at most one silent re-read.
- **D4 outcomes**: the silent outcome calls `queueRefresh` and re-reads metadata only, so the G3 order speaks once.
- **`PanelCardBody` hosts**: `PanelCard`, `MobilePanelStack` and `StoryMemberBody` are the only three; task 3.4 names all of them.
- **Plain first load, no run**: rows and `runs/latest` name the same run, so nothing is read or spoken.
- **Size**: each part closes a named gap. I found nothing to remove.

### Stated selection criterion
"close G1-G5; keep every HEL-1094/1174/1207/1392 rule; no extra request in the normal case."

### Prior change requests
- skeptic-design-1.md #1: "**`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.**" —
  RESOLVED (D0, probe 1.5, mutation "old write order").
- skeptic-design-1.md #2: "**Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most
  once".**"
  - Write order: RESOLVED (stated as "Accepted limit", which the request allowed).
  - Announced ids: RESOLVED (D3 keeps the set and checks it inside `announce`).
- skeptic-design-1.md #3: "**A card that subscribes after its rows settled, and after the run was handled, is never checked.**" —
  RESOLVED (D4 also checks when the pipeline id becomes known; spec scenario, test and mutation).
- skeptic-design-1.md #4: "**D3 contradicts the spec on cards that are already current.**" — RESOLVED (`announce` skips equal cards).
- skeptic-design-1.md #5: "**"Absent" has two meanings.**" — RESOLVED (explicit `null` in D2, the spec, tasks 2.2/2.3).
- skeptic-design-2.md #1: "**D4's refresh is dropped in the exact case it exists for (G3), so the card still stays out of date.**" —
  RESOLVED (D4 requires `queueRefresh`; probe 1.3 uses the real `usePanelData`; mutation).
- skeptic-design-2.md #2: "**A reconnect still re-reads and announces to current cards, and D1 makes that more common.**" — RESOLVED for
  the order it gave (`announce` skips equal cards, and D4's "learned later" rule stops the card's own check; tests in 4.2).
- skeptic-design-2.md #3: "**One run can be announced twice: by the comparison, then by its live event.**" — RESOLVED (set checked
  inside `announce`; test and mutation).
- skeptic-design-3.md #1: "**D4's check on mount judges an old rows window, so it announces an update on a plain return to a
  dashboard.**"
  - Insight card on every return: RESOLVED (invalidated window, held run `undefined`; test 4.2).
  - The same Output on dashboards X and Y: RESOLVED (same rule; test 4.2 and mutation).
- skeptic-design-3.md #2: "**The new concurrency of `reconcile` needs two guards that D1 and D3 do not state.**"
  - (a) late answer: RESOLVED (D1's discard rule; test and mutation).
  - (b) announced set on the reconnect path: RESOLVED (inside `announce`; test 4.2 uses the B-then-A order).
- skeptic-design-4.md #1: "**D4 treats "different" as "behind", but the last known run can be OLDER than the card's rows. A normal return
  to a dashboard then re-reads current rows and can announce an old run.**"
  - Return visit: RESOLVED for an Output whose pipeline is already known (D4 "learned later"; test for both R1 cases). The new rule
    is not defined for an Output whose pipeline is not known yet; that is change request 1, a new finding about the new text.
  - Poll just before the event: RESOLVED (same rule; test 4.2).
  - Retention: RESOLVED (same rule).
  - Tests and mutation asked for: RESOLVED (tasks 4.2 and 4.5).
- skeptic-design-4.md #2: "**D4 does not say whether the "already announced" branch speaks, and one reading announces a run twice in G3
  itself.**" — RESOLVED (D4 "One spoken update per run"; probe 1.3 asserts exactly one spoken update; mutation).

### Criterion drift
Unchanged from rounds 2, 3 and 4.

### Verdict: REFUTE

### Change Requests

1. **D4 compares with a number the rows request cannot look up on the first load of an Output.** D4 says: "The fan-out numbers each
   change of a pipeline's last succeeded run; a page-0 request stores the current number when it starts, next to `generation`." The
   natural reading is one number per pipeline, looked up like `generation`. But a request starts from an `outputId`. The pipeline is
   learned only when the Output's metadata arrives (`outputMetaCache.ts:168`, `registerOutputPipeline`), and on a first load rows and
   metadata are requested at the same time. So `pipelineIdOfOutput(outputId)` is `undefined` at that moment, on the main path of this
   ticket. The design does not say what is stored then, and both obvious choices are wrong:
   - *Unknown means never behind*: G2 and G3 are not fixed on a first load. The planned probes would catch this.
   - *Unknown means 0*, which is what `currentGeneration` does today: the defect from round 4 returns for a second Output, and no
     planned test catches it. Order: dashboard X shows Output O1 of pipeline P, and the page knows R1. The user leaves X and R2
     finishes. The user opens dashboard Y for the first time; it shows O2, also of P. O2's rows request stores 0 and returns R2. The
     metadata arrives before `runs/latest` answers. The check sees R1 (number 1, so "learned later") different from R2. If R1 was only
     adopted, it is announced and spoken; otherwise the rows are read again. Both are on a plain open, with current data. The test
     "one Output on two dashboards" does not cover it, because there the pipeline is already known.

   Required: state that the number is ONE counter for the whole page. Each change of any pipeline's last succeeded run takes the next
   value, that value is kept with the pipeline's last succeeded run, and a page-0 request stores the counter's current value. No
   pipeline is needed at the start of the request, and the comparison is right in every order I traced. This changes one sentence and
   adds no mechanism. In 4.2, add the X/Y order above with two different Outputs of one pipeline, for R1 adopted silently and for R1
   announced (one rows request, no spoken update). In 4.5, add the mutation "number looked up per pipeline, 0 when unknown".

This is the only blocking point. Everything else is ready to implement.

### Non-blocking notes
- The new page-level state (last succeeded run, announced set, counter) must also be cleared by `resetRunBaselines`, the test helper,
  or tests can leak into each other.
- `paginationHydrated` windows (`warmRestore.ts:75`) are built field by field, so the two new fields stay absent there without extra
  code, as D3 wants. `warmStore.ts` lists its allowed keys, so leave the new fields out of it.
