## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 9004b57f4b12d9a83744a71c47d49498ebb20d67. No code yet; the change directory is untracked in the worktree.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Round-1 CR1 (incremental top-up deadlock): resolved in the design.** D1 now admits by one up-front claim per loader unit,
  taken only while the unit holds nothing, and growth is non-waiting. Under C1 no holder waits on the rows pool, so no
  wait-for cycle can form inside it. `WeightedReadPool.acquire` with `maxWait <= 0` fails at once (DefaultReadPools.scala:39),
  so the non-waiting grow is implementable on the existing class. D1's reply to HEL-1963 D7 now admits that large reads
  are serialised across tenants and routes that to D9 (i). Task 2.2 asks for a red-first deadlock spec, and 4.2 includes
  the "make grow wait" mutation.
- **Round-1 CR2 (intra-run deadlock): the deadlock is resolved, but the fix adds a new defect (CR 2 below).**
  `InProcessExecutionBackend.execute` loads roots with `Future.sequence` (lines 54-56) and then calls `executeTree`
  (line 64). One group claim before any root starts removes the hold-and-wait. Task 2.5 covers it, and 4.2 has the
  "claim per root" mutation.
- **Round-1 CR3 (secondary frames unpriced): resolved in intent.** The hold stays open until the consuming step completes.
  The mechanism needs a per-node context: `makeContext` is built ONCE per walk (EngineTreeWalkOps.scala:179), so wrapping
  `secondaryRows` alone cannot see when one step completes. There is a precedent for a per-node `ctx.copy` at
  EngineTreeWalkOps.scala:207. Join, union and lookup each read at most one secondary (JoinStep:113, UnionStep:96,
  LookupStep:124), and the walk has no `Future.sequence`/`traverse`. So no step holds one secondary while it waits
  to claim another. See the notes.
- **Round-1 CR4 (cross-pool cycle): resolved.** `DefaultReadPools`/`LargeReadGate`/`WeightedReadPool` are used only by
  REST code (grep: LargeReadGate.scala, DefaultReadPools.scala, RestApiConnectorDriver.scala, ReadReservations.scala,
  RestRequestIssuer.scala, plus SourceReadLimits). A run's group, a standalone read and a secondary each take their
  rows claim before any slot, body, parse or permit. A holder of REST capacity therefore never makes a waiting
  rows-pool acquisition. The order argument holds.
- **Round-1 CR5 (honesty of D7/D8): resolved.** D7 rule 2 is labelled "explicitly not an instance bound once two runs are
  walking". D8 says the walk residual stays open and goes to follow-up triage. Task 1.6 records the margin as a go/no-go.
- **Spec MODIFIED delta:** I diffed it against `openspec/specs/source-read-limits/spec.md` (requirement at line 359). The
  only changes are the rows-pool busy clause, the scenario wording and one added scenario. Nothing was dropped silently.
- **SQL driver reserve:** `SqlReadCaps.driverReserve` is `maxRowBytes` (8 MiB) for MySQL and `fetchBufferBytes`
  (32 MiB) otherwise (SqlReadCaps.scala:12). D2's SQL claim includes the reserve in full.
- **CSV/text/PDF/dataset loads** (EngineSourceLoadOps.scala:24-108): the CSV bytes come from `urlFetch` or
  `fileSystem.read`, and dataset rows from `readDatasetRows`. Each is in memory before any parse, while holding no pool
  capacity.

### Verdict: REFUTE

The revision fixes the round-1 deadlocks with a sound argument. But it introduces a fail-fast regression for the most
common run shapes (CSV-rooted and dataset-rooted runs, which include write-back auto-runs). It also leaves new
busy-failure modes of its own scheme out of D9. And proposal.md still describes the round-1 design.

### Change Requests

1. **proposal.md contradicts the revised design.** It still says a SQL read "reserves its driver reserve before it
   executes and tops up in chunks". That is the incremental scheme D1 rejects as deadlocking. It also says "a secondary
   (join/union/lookup) load and every non-run caller release when the load returns", where D4 holds a secondary until its
   consuming step completes. And it says only that "past the pool, a load waits a bounded time", with no mention of the
   immediate refusal of a non-waiting grow. Rewrite What Changes to match D1, D2 and D4: up-front claims, non-waiting
   growth, the run group claim, the secondary hold, and the two refusal paths (after the wait, and at once on an
   overflowing grow).

2. **D4: CSV/text/PDF/dataset roots that contribute 0 make every CSV- or dataset-rooted run fail at once under
   contention. The outcome also depends on a race in mixed runs.**
   - A run whose only root is CSV or dataset has a group claim of 0. Its rows are charged only by a non-waiting grow.
     So it never waits: whenever free capacity is below its estimate, it fails busy at once. A standalone sample of the
     same source takes a WAITING claim (D2: "acquired right after the DB read returns (holding nothing)") and would
     succeed.
   - These are today's most common runs: the first-run CSV build (`POST /api/first-run/dashboard`), persona templates,
     and every dataset write-back auto-run (HEL-1093). A busy-failed auto-run is a failed run. It is not a guard
     rejection, so HEL-1504 does not re-arm it.
   - In a mixed run, the group claim is the sum capped at capacity. Two 25,000-row SQL roots claim about
     2 x (32 + 98) MB, capped at 256, which is the whole pool. The CSV root's grow then fails even on an IDLE instance,
     unless a SQL root has already finished and shrunk. Whether the run succeeds depends on completion order.
   - D9 (ii) describes this as "a read whose real estimate passes its claim". That hides the fact that, by
     construction, every such root passes its claim of 0.
   - The unit holds nothing when the bytes or rows of these kinds are known, so C1 allows a waiting acquisition at
     that point.
   Required:
   - Read the raw input of byte-known roots (the CSV/text/PDF bytes, the dataset rows) BEFORE the group claim, holding
     nothing. Fold their estimates into the one group claim. Or give another C1-compliant scheme under which these runs
     wait like their standalone loads do.
   - Fix D9 (ii) and the spec scenario "refused because the source rows pool stayed full" to match.
   - Add to 2.5 a CSV-only run and a dataset-only run under contention: they wait, then succeed or fail only after the
     bound.
   - Add to 2.5 a mixed run whose capped group claim leaves no room for its CSV root on an idle pool. It must be
     deterministic.

3. **D9 is missing two new busy-failure modes of the claim scheme, both for workloads that work today.** The ticket AC
   and the owner ruling require both to be named and measured.
   - (a) **Per-instance SQL concurrency ceiling at the DEFAULT row cap.** Each claim includes the full driver reserve, so a
     1,000-row PostgreSQL read claims about 32 + 3.9 = 36 MiB. At 256 MB, at most 7 such reads run at once per instance,
     across all tenants. The 8th waits. With slow remote databases (holders up to the 30 s SQL deadline, which equals the
     wait bound), it fails busy at 30 s. Today any number run. D9 (i) speaks only of "large reads", and workload (a) tests
     only 4 concurrent default-cap reads, below the ceiling. Required: state the per-kind default-cap concurrency
     ceiling in D9 with numbers (PostgreSQL vs MySQL reserve). Add a D6 workload above it, with its slow-holder variant.
   - (b) **Starvation of large claims.** `WeightedReadPool` grants any claim that fits even while a larger one waits, and
     has no ageing (DefaultReadPools.scala:35, 54-57). Group claims are now capped AT capacity, so a run with two large
     SQL roots (workload (c)'s shape) is admitted only when the pool is completely empty. A steady trickle of small
     claims (samples, default-cap reads, secondaries) or non-waiting grows can keep it from emptying. The run then fails
     busy at 30 s with no slow holder at all. Required: name this in D9 and measure it (a large claim against a
     continuous small-claim load), or adopt an anti-starvation rule. For example, once a waiter has waited longer than a
     threshold, new claims queue behind it. That rule does not break C1, because waiters hold nothing.

4. **D7 rule 1 is ambiguous, and the archived numbers already show the candidate fails it.**
   - In workload (c) the roots load concurrently under one group. So the relevant figure is the in-flight peak: real
     estimates PLUS each SQL root's driver reserve. On the archived numbers that is about 112.3 + 32 + 112.3 + 32 + 2 x
     ~18 ≈ 324 MB. The kept figure alone is about 260 MB. Both exceed the 256 candidate.
   - Rule 2 at about 324 MB: 640 + 122 + 192 + 324 + 192 = 1,470. That leaves 66 MB for idle live heap, where the
     design's own working figure is about 130 MB.
   - Required: define "real estimate of a root set" in rule 1 as the concurrent in-flight peak including driver
     reserves. State in D7 that, on the archived numbers, rules 1 and 2 are expected to conflict for workload (c). List
     the options task 1.6 will put to the owner, for example: workload (c) as the realistic ceiling, the walk allowance,
     or pricing the reserve only while a batch is in flight. Then 1.6's stop is a planned decision, not a surprise.

### Non-blocking notes

- **D4 secondary mechanism:** say that the hold is attached through a per-node `ctx.copy` at the node evaluation site
  (the existing pattern at EngineTreeWalkOps.scala:207) and closed after that node's future completes. Wrapping the
  once-per-walk `secondaryRows` (EngineTreeWalkOps.scala:179) cannot see when a step completes.
- **D8 residuals:** CSV/text/PDF bytes (up to the 15 MiB CSV cap, and URL fetches) are in heap before any reservation,
  with no limit on how many load at once. Only the dataset kind's pre-reservation allocation is listed. Add these
  beside it with their measured worst size.
- **D5** "never past the load's own deadline (SQL whole-read deadline...)": the SQL claim is taken before the connection,
  and so before the SQL deadline starts. State which deadline bounds the claim wait for a standalone SQL read and for a
  run group.
- **WeightedReadPool.acquire** `require(weight <= capacity)`: a grow larger than the capacity throws
  `IllegalArgumentException`, not the busy refusal. Clamp it or map it to busy in `RowsHold.grow`, and cover it in 2.1.
- The test and mutation plan (2.1-2.8, 4.2) is otherwise sound. Add a "zero-contribution root waits" mutation once
  CR 2 lands.
