## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed commit `4d4d8e6f1ffc4b3bfc8b463fc50d87e7c4f48b6d` plus the uncommitted change directory (design.md sha256 `10a70d82…`). `prior-reports.sh`: `READY count=4`.
All three requests of round 4 are answered, and the normal flow of D7a holds.
One new sentence is wrong: "up to 4 of those can join the next window's 4". The number is up to N, not 4. With 12 or more webhook-fed pipelines the model never recovers from one disturbance: the sender uses all 10 of the owner's run slots in every window. The ruling excludes that.
My round 4 report suggested the "up to 4" figure. It was wrong there too.

### What I verified (with evidence)

**The round 4 changes, against the code:**
- **Dataset write after a guard rejection.** The flag is false after `rearmAfterGuardRejection`, so `upsertDebounce` takes `GREATEST` as today. A delivery on that pending row changes neither the time nor the flag. Holds.
- **"Claimed otherwise".** `claimed_at + 60 s` is now a lower bound of the search. It is at most `now + 60 s`, so `60 + 30 x (N - 1)` is unchanged. Round 4's probe already ran this shape: :75 instead of :60.
- **Exception for a dataset write's run.** It matches the code: a delivery clears `claimed_at`, so `unclaim` and the re-arm miss the row.
- **Arm order.** The arm runs after the commit, so a run whose admission snapshot includes the arm's generation also reads the delivery. No delivery is lost.
- **`run_armed` by payload id.** A replaced payload matches no row, so a slow arm cannot mark a later delivery.
- **Migration.** V170 is free on `origin/main` (highest V169). `openspec validate --strict`: valid.

**The guard, against the code:**
- The rate bucket is a fixed 60 s window, and a rejection waits for the next bucket (`PipelineRunGuardRepository`). So all rejected rows become due at the same instant.
- A rate slot is taken BEFORE the concurrency cap is checked (`PipelineRunExecutor`). A run refused by the cap at that point has used a slot without running. `PipelineAutoRunDebounceFirer` says the same in its HEL-1504 comment.
- The firer's pre-flight avoids that only when it can already see runs in flight. Rows that fire together pass it together.

**Simulation** (a model of D7a plus those guard rules, not the real backend; a delivery every 2 s, one disturbance at minute 10, then six hours; no database used). "Full" means 10 of 10 slots used in a 60 s window, counted from minute 16, out of 344 windows.

| Webhook-fed pipelines | Disturbance | Full windows, D7a as written | Real runs per window | Full windows, re-armed rows kept 15 s apart |
| --- | --- | --- | --- | --- |
| any (8 to 30) | none (control) | 0 | 4 | 0 |
| 10 | instance down 5 min | 2 | 4 | 0 |
| 12 | instance down 5 min | 344 (all) | 3 | 0 |
| 12 | owner holds the 3 run slots for 3 min | 344 (all) | 4 | 0 |
| 20 or 30 | either of the two | 344 (all) | 3 | 0 |

- This assumes that rows due at the same instant all pass the pre-flight before any is admitted. That is plausible: one `claimDue` feeds one `Future.traverse`, and wakes for one bucket fire together.
- If only 1 to 5 rows pass together, it recovers. It then still fills up to 7 windows after minute 16 (20 to 30 pipelines), and 1 to 3 windows with 10 to 15 pipelines.
- Even with no race, ten pipelines fill the first window after a 3 minute block.
- Retries do not end it, because every delivery resets `guard_retry_count`.
- Scripts and output: `/home/matt/Development/helio/.concertino/runs/HEL-604/evidence/skeptic-design-5/` (`sim.py`, `sim2.py`, `sim3.py` and their `.txt`).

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
- skeptic-design-3.md #1: "**Dataset writes do not "behave as today" on a pipeline that also reads a webhook source.**" — RESOLVED (`armed_by_delivery`, the wake at `now + 5 s`, the mixed-pipeline test in 4.6)
- skeptic-design-3.md #2: "**One steady sender can still use up the owner's whole run budget.**" "Required: a bound per owner, with the resulting maximum wait stated. [...] Add a test with more pipelines than the share." — UNRESOLVED in part
  - The bound, the stated wait and the ten-pipeline test are there and hold in the normal flow.
  - The bound does not survive a guard rejection. See request 1.
- skeptic-design-3.md #3: "**"The last delivery is always read by a run" has a third exception that is not stated.**" — RESOLVED (`run_armed` and the tick; the 10 minute limit is stated)
- skeptic-design-4.md #1: "**After a guard rejection, a dataset write ignores the Retry-After. Today it keeps it.**"
  - "D7a and task 2.12 say that `rearmAfterGuardRejection` sets the flag to false." — RESOLVED (both say it)
  - "Task 4.6 tests: delivery-armed row, guard rejection, dataset write, due time stays the Retry-After." — RESOLVED (task 4.6, and a spec scenario)
  - "D7a says whether deliveries still keep 15 s from such a re-armed time. Clearing the flag also removes it from the occupied times. Up to 4 rejected runs can then start together at the next window, beside that window's own 4, so "leaving 6" does not hold for that one window." — RESOLVED as asked (D7a says it). The number, which came from my report, is wrong: request 1.
- skeptic-design-4.md #2: "**The table's last row breaks the 15 s spacing that step (2) guarantees.**" "Required: make it "the smallest time as in (2), and also at least `claimed_at + 60 s`". [...] Give 4.6 a case with a second pipeline near `claimed_at + 60 s`." — RESOLVED (the table row and task 4.6)
- skeptic-design-4.md #3: "**Task 4.5 contradicts the new hash-in-log rule.**" "Required: 4.5 asserts the token absent at every level with Slick's loggers included, and the hash absent at INFO and above." — RESOLVED (task 4.5)

### Criterion drift

Unchanged for D1, D2 and D7a.

### Verdict: REFUTE

### Change Requests

1. **After a guard rejection, a steady sender can take the owner's whole run budget, and with 12 or more pipelines it may never give it back.**
   - **Cause.** `rearmAfterGuardRejection` clears `armed_by_delivery`, so rejected rows lose their 15 s spacing. While the owner is blocked, new rows keep being scheduled, are rejected, and join them. All of them fire together at the next window: up to one per webhook-fed pipeline. Up to 10 slots are used and about 3 runs start. The rest go to the window after that.
   - **Effect.** The owner's manual runs get `429`, and scheduled runs lose their occurrence. D7a calls this one window with at most 4 extra runs, and calls the guard "the backstop". Here the guard's own retry creates the burst.
   - **Required.** Rejected delivery-armed runs keep their spacing, and dataset writes keep the Retry-After. One way that does both:
     - Add a nullable `not_before` to the debounce row (V170).
     - For a row with `armed_by_delivery` set, the re-arm takes the owner's advisory lock and runs the D7a search from the Retry-After. It keeps the flag and stores the Retry-After in `not_before`.
     - `upsertDebounce` on a flagged row takes `GREATEST(not_before, now + 5 s)` and clears both. That equals today's result.
     - A row without the flag is re-armed exactly as today.
     - In the simulation this spacing brings the budget back to 4 per window at once, or after one window when the instance was down.
   - Replace the sentence "up to 4 of those can join the next window's 4". Say what a pile-up of overdue rows can still do: one full window.
   - Task 4.6: add twelve or more pipelines of one owner, a guard block of 3 minutes, then the stream continues. Assert that `pipeline_run_rate_window` is back to at most 4 per window within a stated time. The present case "guard rejection during a stream" could pass with one pipeline.
   - The alternative is the driver's explicit acceptance of this case, recorded in D7a with the true numbers.

### Non-blocking notes

1. `armForDelivery` must lock the debounce row (`SELECT ... FOR UPDATE`) before it chooses a table row. The advisory lock does not stop a claim between the read and the upsert. A row read as pending and then claimed would get a time without the `claimed_at + 60 s` bound.
2. A small gap in the 15 s rule remains. When a delivery moves a claimed row to its next time, the run about to start has no record yet, so another pipeline's arm cannot see it. It lasts from the claim to the run record.
3. The concurrency cap (3) is separate from the 10 per 60 s. At 4 starts a minute, runs longer than about 45 s hold all three slots, and the owner's manual run is refused. Dataset writes can do this today and the ruling names only the rate budget. State it, and use short runs in the scenario "a manual run by the owner is admitted".
4. The spec scenario "at least once in every 330 seconds" measures from the delivery. Run to run it can be a few seconds more, so give the test a tolerance.
