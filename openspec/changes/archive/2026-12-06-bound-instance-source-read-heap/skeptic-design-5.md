## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD 9004b57f4b12d9a83744a71c47d49498ebb20d67. There is no code yet; the change directory is untracked.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Round-4 CR1 (shared request deadline): resolved.**
  - D5 (design.md, "The claim wait is passed by the caller") now sets ONE absolute claim deadline per request-bound
    request (`start + SourceRowsRequestWaitSeconds`). The run's group claim and every secondary claim its walk makes
    wait at most until that instant.
  - The deadline is carried as a `ClaimBudget` on the execution context. D4 ("Secondary load") says a secondary claim
    inherits its run's `ClaimBudget`: the shared deadline in a request-bound run, the per-claim background bound
    otherwise.
  - Task 2.6 adds a step-preview or dry-run case with two join secondaries, required to be red with per-claim 10 s
    waits. Task 4.2 adds the matching mutation.
  - **The pool already handles an expired deadline.** If a secondary's deadline has passed, `deadline - now <= 0` is
    passed as `maxWait`. `WeightedReadPool.acquire` (DefaultReadPools.scala:40) drops such a waiter at once and
    completes it `false`, so the result is an immediate busy refusal, not an exception or a wait.
- **Round-4 CR2 (D1 and Risks wording vs fairness): resolved.**
  - D1 says small reads "are not queued behind a large one until that larger claim has waited past the fairness
    threshold (D5)".
  - Risks says the same.
  - A grep for "never queued" across design.md, tasks.md, proposal.md and spec.md finds nothing.
  - This matches spec.md's requirement text and its two fairness scenarios.
- **Round-4 CR3 (grow vs fairness): resolved.**
  - D5 names a separate `tryGrow(weight)` entry point. It bypasses the fairness check and never waits, and the design
    says explicitly "never by a `maxWait == 0` convention".
  - Task 2.1 adds a case where a holder's `tryGrow` that fits is granted while an aged waiter is present.
  - Task 4.2 adds the mutation "apply fairness to `tryGrow`".
  - The pool's existing structure supports this: one lock and a `used` counter (DefaultReadPools.scala:28-35), so
    adding a non-waiting fit-check entry point is straightforward.
  - Fairness stays a constructor option that defaults to off, so HEL-1961's pools are unchanged (3.6a).
- **Non-blocking notes from round 4:**
  - Task 3.1 now names `SourceRowsClaimBytesPerDatasetValue` (conditional on task 1.6).
  - The phrase "insight-free async run paths" is gone (a grep for "insight-free" finds nothing). The background list
    now defers to the task 1.6 enumeration.
- **No new contradiction or scope gap that blocks implementation.**
  - Standing constraint C1 still holds: only units holding nothing wait, and grows never wait.
  - Every AC still maps to a task:
    - the per-instance bound: D8 and 5.2;
    - the bounded wait and curated busy refusal: D3, D5, 2.6 and 4.2;
    - BEFORE/AFTER measurements: tasks 1 and 5;
    - realistic workloads plus an owner ruling before shipping: D6, D9 and the task 1.6 STOP.
  - No placeholders remain. A grep for TODO/TBD finds nothing. The deferred numbers are deliberately routed to task 1
    measurements and an owner ruling, as the brief states.

### Verdict: CONFIRM

All three round-4 change requests are resolved in design.md, tasks.md and spec.md. I found no defect that would make the
implementation wrong or leave an AC unmet.

### Non-blocking notes

1. **The two-join test (task 2.6) is not red as worded.** It says "against a pool held full". With the pool fully held,
   the root GROUP claim also waits its 10 s and fails, under the shared deadline and under per-claim waits alike. The
   request never reaches the secondaries, so the case is green under the 4.2 mutation.
   - For the case to discriminate, the root claim must be admitted at once while the secondaries' claims do not fit.
     For example, use a root whose claim is about 0 (an empty dataset; `acquire(0)` fits a full pool) and secondaries
     whose claims exceed the free capacity.
   - The roots' release at walk start must also not free enough room for the secondaries.
   - The 4.2 mutation requirement would expose this if it were missed, but the executor should build the setup
     deliberately.
2. **proposal.md line 27 is stale.** It still says a claim fails "after its bounded wait (30 s)". D5 now has two bounds:
   a shared 10 s request deadline (candidate) and a 30 s per-claim background wait. Align the proposal.
3. **Zero-weight claims under fairness need a decision.** `acquire` with fairness on queues a new claim behind an aged
   waiter even when its weight is 0 (an empty dataset, or a claim made after a shrink). That is harmless, but it is
   implementer-visible. Decide whether a 0-weight claim bypasses fairness (it cannot starve anyone) and pin it in 2.1.
4. **D5 accepts a residual: an expired shared deadline refuses at once.** A request-bound walk whose earlier reads were
   slow gives its later secondary claims a near-zero wait, so they refuse busy at once if they do not fit. This is
   correct behaviour. Mention it in D9 (vi) so the owner sees it alongside the 10 s value.
