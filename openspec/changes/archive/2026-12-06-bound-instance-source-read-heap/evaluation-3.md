## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD e033d43fc434b8350da18139a197ce47ca086e96 (cycle-3 commit 3b7d763a6 plus a clean merge of origin/main). The live base is
17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6. Backend only: no `frontend/**` change, and the merge adds no frontend diff against the base.

Gates I ran on HEAD (lane DB, `nice -n 19 sbt -J-Xmx3g`, sequential shards; logs in `/home/matt/Development/helio/.concertino/scratch/HEL-1987/eval3/`).
Every shard reported hel1468-guard failed=0:

| Shard | Passed | Failed |
|---|---:|---:|
| `SourceRows*` + read-limit suites + `*DraftPreview*` + `SourceRowsSampleBusySpec` | 363 | 0 |
| `com.helio.domain.*` (all, including `SourceRowsGroupAllotmentSpec`, which failed in cycle 2) | 4376 | 0 |
| `com.helio.infrastructure.*` (not run by the executor) | 1274 | 0 |
| `com.helio.eval.*` (not run by the executor) | 5 | 0 |
| `services.pipelines.*` | 982 | 0 |
| `services.sources.*` + `services.patchsets.*` | 933 | 0 |
| `api.routes.sources.*` | 243 | 0 |
| `api.routes.pipelines.*` | 1141 | 0 |

`npm run check:scala-quality`: clean. `SourceRowsPool.scala` is 231 lines.

Between them, my shards (cycles 1-3) and the executor's post-merge shards (cycle3-done.md) now cover every backend test package.

### Phase 1: Spec Review — ESCALATION (one owner decision open; everything else PASS)

Cycle-2 change requests:
1. **CR1, allotment race: resolved.** `canStart(want) = running == 0 || free >= want`. A root in a group now starts only with its whole claim, or
   alone with everything the unit still has, so the 8 MB fragment from cycle 2 cannot happen. `SourceRowsGroupAllotmentSpec` "sql2 finishes before
   sql1" uses latches to fix the completion order, and the red run on the cycle-2 rule is recorded (`evidence/red-cycle3-allotment-race-and-wait-bound.txt`).
   It is green in my full `domain.*` shard, the same shard that failed it in cycle 2.
   - Red-first: only the sql2-first case was red. That is the defect case. The "sql1 first" and "REST first" cases are correct controls for
     the opposite and impossible orders, and a control is not expected to be red. Accepted.
2. **CR2, bounded in-unit wait: resolved as option (a).** A queued ticket is removed by a `WeightedReadPool.timer` task once
   `budget.remaining()` passes, and the root gets `None`, which is the curated busy refusal. The race against `drain` is handled correctly: both
   take the lock, the timer checks `indexOf`, and both complete the promise with `trySuccess`. Pinned by the "end in the curated busy refusal at
   the unit's claim budget" case (red on the cycle-2 code).
3. **CR3: resolved.** D4a and the `RowsHold` scaladoc both say largest claim first, ties by position, and state the whole-claim start rule.
   "root position order" no longer appears.
4. **CR4: resolved.** D12.1 matches the owner's words again ("keeps realistic workload (c), about 345 MB claimed, working"). The correction is in
   a separate "Executor note, cycle 2/3 (not part of the ruling)".
5. **CR5: resolved.** tasks.md 2.6 is unchecked and annotated with the cases not written and what stands in for them.
6. **Non-blocking items:** PDF pre-charge extraction is added to D8's residuals for follow-up. SQL pool injection was skipped; it was
   non-blocking and stays so (production behaviour is identical).
7. Workload (c) end to end after the fix (fast REST, slow REST, and (d)): 15/15 complete, none refused. This now holds against the controlled
   completion order too, not only one lucky schedule.

**Open: the start rule creates a NEW busy-failure mode on an idle instance. It is not covered by the four owner-accepted modes.**

The orchestrator asked whether it is covered by "serialisation of large reads across tenants". My answer: it is not covered; it is a new mode.
- The accepted mode is about units from different requests or tenants competing for the shared pool, on a busy instance.
- The new failure happens inside ONE run, on an otherwise IDLE instance, with no contention at all. In a capped group (root claims over
  352 MB, e.g. two 25,000-row SQL roots, or a 25,000-row SQL root plus a large REST root), the second large root waits for the first to
  finish. That wait is now bounded by the claim budget: 10 s shared per request, 30 s per claim in the background. So the run fails busy when:
  - **request-bound:** the first large root reads for more than 10 s. A 25,000-row read from a slow remote database can take up to its 30 s
    deadline.
  - **background (scheduler, auto-run, backfill):** the first large root reads for more than 30 s. This is reachable with a large paged REST
    root, whose paging budget is 120 s. A SQL first root ends at its own 30 s deadline, so the background SQL+SQL case is only an edge.
- The in-unit queue is head-of-line. In workload (c), both REST roots (40 MB each, which fit the 160 MB still free) queue behind the second
  SQL root, so they are refused too. The whole run fails, not just the second SQL root.
- Before HEL-1987 the same run read all roots at once and succeeded whenever its slowest root finished in time: under Pekko's 20 s for a
  synchronous run, and without limit in the background.

So a workload that works today now fails busy:
- **request-bound:** a capped-group run whose first large root reads for 10-20 s;
- **background:** any capped-group run whose first large root reads for more than 30 s.

The ticket's AC 4 and the driver brief both require an owner ruling before shipping for exactly this. D12.5's list does not name it, and it
was not measured with a slow first root. The unit spec pins the mechanism only with a 500 ms injected budget.

### Phase 2: Code Review — PASS
- The new `RowsHold` scheduling is small and lock-disciplined. Promise completion happens outside the lock in `drain`, and `trySuccess` keeps
  the timer and `drain` race safe. The `startMin` plumbing and `SourceRowsStartChunkBytes` are removed cleanly, with no dead code left behind.
- C1 holds: the in-unit wait is not a pool acquisition, and growth is still `tryGrow`.
- C2 values are unchanged.
- No inline FQNs, and every file is under budget.

### Phase 3: UI Review — N/A
No UI-affecting file changed.

### Overall: ESCALATION

```
Verdict: ESCALATION
Question: Is the new in-run failure mode (on an otherwise idle instance, a capped-group run, meaning root claims over 352 MB such as two 25,000-row SQL roots, serialises its large roots, and its queued roots are refused busy once the first large root reads longer than the claim budget, 10 s for a request-bound run and 30 s for a background run) accepted as a fifth busy-failure mode, or must it be changed before shipping?
Options: (A) accept as named, a fifth mode next to D12.5's four; (B) accept for request-bound runs only, and let a BACKGROUND unit's in-unit wait run until its sibling finishes (bounded by the sibling's own read deadline, 30 s SQL or 120 s REST paging), since no HTTP timeout applies there; (C) B, plus let a smaller queued root start ahead of a head that does not fit when the free share covers its whole claim, so a large root's wait never refuses the small roots of the same run; (D) reject, and resize (the pool or the SQL claim coefficient) so (c)-shaped runs are not capped
Context: Cycle 3 fixed cycle 2's fragment race correctly with a whole-claim start rule and bounded the resulting in-unit wait by ClaimBudget, as evaluation-2 recommended. The side effect is a run that fails on an idle instance with no contention. That is not "serialisation of large reads across tenants", which is about contention between units. Before HEL-1987 the same run read its roots concurrently and succeeded if its slowest root finished in time (under 20 s on a synchronous route, without limit in the background). Measured: (c) with fast SQL is 15/15 ok. The slow-first-root case is pinned only by a unit spec with a 500 ms injected budget and is not measured end to end. Evaluator recommendation: B for certain (background runs have no client to answer and today's behaviour is kept), C if the executor can do it with a latch-ordered spec, and the request-bound part accepted under A and stated in D9, spec.md, measurements.md and the PR.
```

### Change Requests
This is the last budgeted execution cycle. Every item below is a narrow, named one. Items 1-2 can only be finished after the owner rules.
1. **(narrow, documentation, after the ruling)** Name the mode the owner rules on in design D9/D12, in `specs/source-read-limits/spec.md`, in
   measurements.md, and in the PR body. For the spec: one sentence in the ADDED requirement, plus a scenario "A run whose large roots must run one
   after the other fails busy when the first outlasts the claim budget", or whatever the ruling says.
2. **(narrow, measurement)** Run workload (c) end to end with the FIRST SQL root slowed past 10 s (HEL-1963's `DelayingTcpProxy`, request
   budget), and record the outcome and timing in measurements.md. Add this to `SourceRowsWorkloadSpec`'s gated scenarios. It is the
   measurement the owner needs; it can run before the ruling.
3. **(narrow, code, only if the owner picks B or C)**
   - B: in `RowsHold.openWhenReady`, do not schedule the ticket timeout when the unit's budget is a background (`perClaim`) budget. The root then
     waits for its sibling, bounded by the sibling's own read deadline.
   - C: in `drain`/`openWhenReady`, let a queued ticket start ahead of a non-fitting head when `free >= its want`.
   - Either way, add a latch-ordered case to `SourceRowsGroupAllotmentSpec` that is red on the current code.

### Non-blocking Suggestions
- `SqlConnectorDriver.runGuarded` still hard-codes `SourceRowsPool.shared` for direct callers. Production behaviour is identical. Pass the pool
  through when the area is next touched.
