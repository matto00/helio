## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed commit `c8529cbb20a4d7750f7dae364556bec6b3cbad75` plus the uncommitted design.md (sha256 `a755af93…`), tasks.md (`437ec92f…`) and the auto-run spec delta. `prior-reports.sh`: `READY count=5`.
Scope: D7a, its spec, tasks 2.12 and 4.6, and the V170 lines. D7a as now written holds the ruling. The two weak points are precision in a sentence and hazards in the test (notes 1 to 3).

### What I verified (with evidence)

**1. The simulation, rewritten from the text of D7a.** Delivery every 2 s, one disturbance at minute 10, 12 / 20 / 30 pipelines of one owner.
Each cell is the worst of 8 variants (all rows pass the pre-flight together or not, 0 to 2 s from claim to run record, 2 seeds) for each run length of 2, 5, 20 and 50 s.

| Disturbance | Rate slots per window after it ends | Full windows (10 of 10) | Later windows |
| --- | --- | --- | --- |
| none | 4, 4, 4, ... | 0 | at most 4 |
| owner spends the whole budget for 3 minutes | 4, 4, 4, ... | 0 | at most 4 |
| owner holds the 3 run slots for 3 minutes | 4, 4, 4, ... | 0 | at most 4 |
| instance down for 5 minutes | 10, 4, 4, ... | 1 | at most 4 |
| every row overdue together | 10, 4, 4, ... | 1 | at most 4 |

- The same model with round 5's rule (flag cleared, no spacing) stays full: up to 110 of about 110 windows with 20 and 30 pipelines. So the model can fail.
- No retries ran out. Longest time between two runs of one pipeline: 182 s (12), 302 s (20), 452 s (30) for runs up to 20 s. With 30 pipelines and runs of 50 to 100 s it is 902 s, because of the concurrency cap (the design states that cap).
- I also moved the disturbance to other points of the 60 s window (0 to 59 s), with 0 to 5 s from claim to run record, and deliveries every 2, 20, 45 and 90 s. No case had more than one full window.

**Where the older script and the sources differ.** `sim.py` was not only a different rule, it also missed code behaviour:
- Its "as in D7a" arm clears the flag and does not space re-armed rows. Its "possible repair" arm is close to the present text, but the retry search had no `now + 5 s` and no 60 s bound. The text says "searches as in (2) from the Retry-After", so both apply. I ran it with and without the 5 s floor: same results.
- It let a re-armed row fire at its exact time. In the code only the 30 s scheduler tick claims a row with `guard_retry_count > 0` (`claimDueForPipeline`). The next delivery sets the count to 0 and arms the wake.
- It deleted the row when the run started. In the code the row stays claimed until the run ends, and a delivery in that time re-arms it.
- It never let retries run out, and the tick did not wait for the runs it submitted.
- With these rules the old text is less bad for one disturbance than round 5 said ("owner holds the 3 run slots" recovers after 1 to 2 windows). It is still never recovered after the others with 20 or 30 pipelines. Round 5's REFUTE stands.

**2. "One whole rate window", and does it recover?** Yes to both, including runs refused by the cap after taking a slot.
- Code order: the pre-flight in `PipelineAutoRunDebounceFirer.fireAutoRun` counts runs in flight; then `PipelineRunExecutor.executeRun` takes the rate slot; then `insertRunIfUnderConcurrencyCap` may refuse. So rows that pass the pre-flight together do spend slots without running.
- With all rows due together: 10 slots used, 3 runs start, 7 are refused by the cap after taking a slot, the rest by the rate limit. Every refused row goes through the spaced re-arm, so attempts come at most every 15 s, and later refusals cost no more than 1 slot per attempt. The next window is at 4.
- Slots taken this way are not returned. They are part of the 10, so the owner's own runs get `429` until that window ends. D7a says this.
- Two limits of the word "one" (note 1). The burst can only spread over two windows if it crosses a window boundary, and it damps itself: once 3 runs are recorded, the pre-flight refuses the rest without a slot. My sweep never produced two full windows.

**3. Task 4.6 carries the cases as a real test.** It names 12, 20 and 30 pipelines, the 3 minute block, an instance down, rows overdue together and cap refusals that took a slot. It is red first. Its measure is `pipeline_run_rate_window`, a real table, with a fixed limit: at most one full window, then at most 4.
- The old rule gives 10, 6, 4 (12 pipelines) or 10, 10, 7 (20 and 30) after the owner-holds-the-cap block, and stays full after the others. The assertion is red against it.
- `AutoRunGuardBurstProofSpec` already drives the real scheduler and guard with one clock, so the test can be built. See notes 2 and 3 for what can make it pass for the wrong reason.

**The rest of the text, against the code:**
- **Dataset writes.** For a flagged row, `GREATEST(not_before, now + 5 s)` equals today's `GREATEST(fire_at, now + 5 s)`: today the refused row's `fire_at` is the Retry-After, and without a refusal `not_before` is NULL, which Postgres `GREATEST` ignores. Rows without the flag are re-armed as today.
- **A delivery during a claim that is then refused.** The token no longer matches, so the re-arm changes nothing and the row keeps its later time (`claimed_at + 60 s`). The delivery is not lost.
- **Maximum wait.** Each other pipeline has one row, so `60 + 30 x (N - 1)` still bounds a new arm with re-armed rows counted. The Retry-After is a guard wait, which the spec excludes.
- **Lock order.** The re-arm takes the advisory lock, then the row, as the arm does. No cycle.
- **V170.** Additive columns, no data DML, free on `origin/main` (highest V169). The file does not have the D7a columns yet; task 2.12 is open.
- `openspec validate webhook-ingest-source --strict`: valid.

No database was used. Scripts and output: `/home/matt/Development/helio/.concertino/runs/HEL-604/evidence/skeptic-design-6/` (`sim6.py`; `run1` to `run3`, each `.py` and `.txt`). This is a model, not the backend; task 4.6 is the proof.

### Stated selection criterion

For the row store (D1): "a store HEL-606/609/610 extend with no migration of rows" (Goals), applied through the D1 table.
For the token (D2): "A PAT resolves to its user and is then narrowed; a narrowing bug is full account access."
For arming (D7a): "30 deliveries a minute against a 5 s window would push it for ever. A delivery therefore arms through its own privileged transaction, `armForDelivery`".

### Prior change requests

- skeptic-design-1.md #1: "**A malformed `Authorization` header writes the live token to the log (breaks C2 and the spec's "no log line" rule).**" — RESOLVED (D4; tasks 2.7 and 4.5)
- skeptic-design-1.md #2: "**A column name containing NUL is a 500 (breaks AC3 and "none of these SHALL be a `500`").**" — RESOLVED (D6; spec scenario "Characters that cannot be stored"; task 4.2)
- skeptic-design-1.md #3: "**D5 step 5 uses the wrong gate call, so a database fault tells a valid sender its token is bad.**" — RESOLVED (D5 uses `decide`; task 4.1)
- skeptic-design-1.md #4: "**Preview has no memory bound in the design.**" — RESOLVED (D9; task 4.2)
- skeptic-design-2.md: CONFIRM, no change requests.
- skeptic-design-3.md #1: "**Dataset writes do not "behave as today" on a pipeline that also reads a webhook source.**" — RESOLVED (`armed_by_delivery`, the wake, the mixed-pipeline test in 4.6)
- skeptic-design-3.md #2: "**One steady sender can still use up the owner's whole run budget.**" "Required: a bound per owner, with the resulting maximum wait stated. [...] Add a test with more pipelines than the share." — RESOLVED (the bound now survives a guard rejection: sections 1 and 2; task 4.6 has 12, 20 and 30 pipelines)
- skeptic-design-3.md #3: "**"The last delivery is always read by a run" has a third exception that is not stated.**" — RESOLVED (`run_armed` and the tick; the 10 minute limit is stated)
- skeptic-design-4.md #1: "**After a guard rejection, a dataset write ignores the Retry-After. Today it keeps it.**"
  - "D7a and task 2.12 say that `rearmAfterGuardRejection` sets the flag to false." — RESOLVED (replaced: the flag stays and `not_before` keeps the Retry-After, with the same result for a dataset write)
  - "Task 4.6 tests: delivery-armed row, guard rejection, dataset write, due time stays the Retry-After." — RESOLVED (task 4.6 and a spec scenario)
  - "D7a says whether deliveries still keep 15 s from such a re-armed time. Clearing the flag also removes it from the occupied times. Up to 4 rejected runs can then start together at the next window, beside that window's own 4, so "leaving 6" does not hold for that one window." — RESOLVED (they do keep 15 s: "keeps the flag")
- skeptic-design-4.md #2: "**The table's last row breaks the 15 s spacing that step (2) guarantees.**" "Required: make it "the smallest time as in (2), and also at least `claimed_at + 60 s`". [...] Give 4.6 a case with a second pipeline near `claimed_at + 60 s`." — RESOLVED (the table row and task 4.6)
- skeptic-design-4.md #3: "**Task 4.5 contradicts the new hash-in-log rule.**" "Required: 4.5 asserts the token absent at every level with Slick's loggers included, and the hash absent at INFO and above." — RESOLVED (round 5 read it; task 4.5 was not in this round's edits)
- skeptic-design-5.md #1: "**After a guard rejection, a steady sender can take the owner's whole run budget, and with 12 or more pipelines it may never give it back.**"
  - "Rejected delivery-armed runs keep their spacing, and dataset writes keep the Retry-After." — RESOLVED (D7a, the `not_before` paragraph; section 1)
  - "Replace the sentence "up to 4 of those can join the next window's 4". Say what a pile-up of overdue rows can still do: one full window." — RESOLVED ("can fill one whole rate window; the guard refuses the rest, whose re-arm spaces them again")
  - "Task 4.6: add twelve or more pipelines of one owner, a guard block of 3 minutes, then the stream continues. Assert that `pipeline_run_rate_window` is back to at most 4 per window within a stated time. The present case "guard rejection during a stream" could pass with one pipeline." — RESOLVED (task 4.6)
  - "The alternative is the driver's explicit acceptance of this case, recorded in D7a with the true numbers." — RESOLVED (not needed)

### Criterion drift

Unchanged for D1, D2 and D7a.

### Verdict: CONFIRM

### Non-blocking notes

1. "One whole rate window" describes a steady sender and a burst inside one window. Two small additions to D7a would make it exact:
   - With slow senders (20 to 90 s between deliveries), a re-armed row waits for the 30 s tick, so two rows can fire together. The next two windows then use up to 6 or 7 slots, not 4, and after that 4.
   - A burst that crosses a window boundary can touch two windows. Also, a start delay of 2 s or more can put 5 starts in one window. The average stays 4.
2. **Task 4.6, clock.** `PipelineRunExecutor` writes `started_at` from `Instant.now()`, not from the injected clock. The 60 s and 15 s rules read `started_at`. In a test over simulated time they would see wrong times. Either set `started_at` to the simulated time after each start, or drive it from the clock. Give `armForDelivery` its `now` as a parameter.
3. **Task 4.6, what can make it pass without testing anything.**
   - Runs must stay in flight long enough to hold the cap (a gated fake engine). Assert that at least one run was refused by the cap after it took a slot; otherwise that case did not happen.
   - Drive both the tick and the wake. A re-armed row fires only through the tick until the next delivery.
   - Align the clock to the start of a rate window and keep the 2 s stream; otherwise note 1 makes "at most 4" fail for a harmless reason.
   - Record the red against the simple rule (flag cleared, no spacing), as a named mutation.
4. D7a still says "every other writer takes only the debounce row". That is no longer true for `rearmAfterGuardRejection`, which takes the advisory lock first. The order is right; correct the sentence.
5. Still open from round 5, note 2: between a claim and its run record, another pipeline's arm cannot see that start once a delivery has moved the claimed row. It costs at most a start slightly closer than 15 s.
6. V170 must also get `not_before`, `armed_by_delivery`, `run_armed`, the partial index, and their lines in the rollback comment. The lane database already has the older V170 if it was migrated, so its checksum will not match; recreate it.
