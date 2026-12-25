## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed commit `4d4d8e6f1ffc4b3bfc8b463fc50d87e7c4f48b6d` plus the uncommitted change directory (design.md sha256 `ee4ce43c…`). `prior-reports.sh`: `READY count=3`.
D7a's structure is right and its stated numbers are right. All three requests of round 3 are answered.
Three sentences are still wrong or contradict each other. The first breaks the ruling on dataset writes. Each fix is about one line plus a test.

### What I verified (with evidence)

**Numbers, recomputed.**
- Per pipeline: at most one pending row, due at least 60 s after its last auto-run. Holds.
- Per owner: due times 15 s apart give at most 4 in any `[t, t + 60)`, so 6 of 10 are left. Holds, except for request 2.
- Worst wait: the search starts at `now + 60` at most. Each other pipeline has one pending row, which excludes an open 30 s interval. Starts of the last 15 s exclude nothing past `now + 15`. So `60 + 30 x (N - 1)` is a true bound, and nearly reached.

| N | worst wait found | stated bound |
| --- | --- | --- |
| 1 | 60.0 s | 60 s |
| 2 | 89.8 s | 90 s |
| 5 | 179.7 s | 180 s |
| 10 | 328.9 s | 330 s |

**Simulation** (own schema on `helio_hel604`, dropped after; D7a in SQL, 0.1 s clock, a delivery about every 2 s, run record 0.2 s after the claim, one hour):
- Ten pipelines of one owner: at most 4 due in 60 s, 15.0 s apart, longest wait 149.9 s, each pipeline starts every 150 s.
- One pipeline: 60 s apart, no starvation.

**Against the code** (`PipelineAutoRunDebounceRepository`, `PipelineAutoRunDebounceFirer`, `AutoRunWakeActor`, `PipelineSchedulerService`, `PipelineRunExecutor`):
- **Delivery after the claim, after the admission snapshot, or during a run.** It writes a new generation and clears `claimed_at`, so `releaseClaim`, `unclaim`, `rearmAfterGuardRejection` and `cancelIfGeneration` all miss the row. The last delivery keeps a pending run.
- **Stale claim.** A delivery re-arms the row sooner than the 300 s path would. No loss.
- **Two instances.** Three sessions arming at once got 0, 15 and 30 s when the lock and the read were separate statements. See note 1 for the wrong shape.
- **Lock order.** No other writer of the debounce row takes the new advisory lock. The keys used today (cycle guard, run concurrency, run open, telemetry, insights) are different. No inversion found.
- **Wake.** A dataset write on a delivery-armed row now sets `now + 5 s` and wakes at that time, so row and timer agree.
- **Lost arm.** `run_armed` with the tick's re-arm closes the instance-stop case, up to the stated 10 minutes.
- **Other facts.** `c150c80cd` is on `origin/main`, whose highest migration is V169. `openspec validate --strict`: valid.

SQL and output: `/home/matt/Development/helio/.concertino/runs/HEL-604/evidence/skeptic-design-4/` (`probe.sql`, `probe.txt`, `sepA.sql`, `oneB.sql`, `two.txt`).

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
- skeptic-design-3.md #1: "**Dataset writes do not "behave as today" on a pipeline that also reads a webhook source.**" "Required: keep the 5 s, or get the driver's explicit acceptance [...] Either way, add a test to 4.6 with one pipeline that reads both a dataset and a webhook source."
  - The 5 s delay: RESOLVED (`armed_by_delivery`, spec requirement "Dataset writes keep their debounce beside deliveries").
  - The lost wake: RESOLVED (row and listener both get `now + 5 s`).
  - The test: RESOLVED (task 4.6).
  - The new flag has a gap of its own, which is request 1 below.
- skeptic-design-3.md #2: "**One steady sender can still use up the owner's whole run budget.**" "Required: a bound per owner, with the resulting maximum wait stated. [...] Add a test with more pipelines than the share." — RESOLVED (15 s owner spacing, `60 + 30 x (N - 1)` stated and confirmed above, ten-pipeline test in 4.6)
- skeptic-design-3.md #3: "**"The last delivery is always read by a run" has a third exception that is not stated.**" "Required: close it or state it." — RESOLVED (closed by `run_armed` and the tick; the remaining 10-minute limit is in D7a and the spec)

### Criterion drift

D1 and D2: unchanged. D7a: same ground. "with no DDL" was dropped because the ruling puts any DDL in V170. `refinement`.

### Verdict: REFUTE

### Change Requests

1. **After a guard rejection, a dataset write ignores the Retry-After. Today it keeps it.**
   D7a changes only `upsertDebounce`. `rearmAfterGuardRejection` sets a new `fire_at` but leaves `armed_by_delivery` true. The next dataset write then sees the flag and takes `now + 5 s` instead of `GREATEST`.
   Reproduced with a re-arm to :45 and a dataset write at :02. The run is due at :07 on a row that was delivery-armed, and at :45 on any other row, as today.
   This breaks the ruling ("dataset writes keep exactly today's behaviour") and the spec's own "or keep a later due time that another dataset write or a guard rejection set, exactly as before". The early run meets an owner who is still over budget.
   Required:
   - D7a and task 2.12 say that `rearmAfterGuardRejection` sets the flag to false.
   - Task 4.6 tests: delivery-armed row, guard rejection, dataset write, due time stays the Retry-After.
   - D7a says whether deliveries still keep 15 s from such a re-armed time. Clearing the flag also removes it from the occupied times. Up to 4 rejected runs can then start together at the next window, beside that window's own 4, so "leaving 6" does not hold for that one window.

2. **The table's last row breaks the 15 s spacing that step (2) guarantees.**
   `GREATEST(earliest, claimed_at + 60 s)` applies the 60 s after the spacing search, so its result is never checked against the owner's other pipelines.
   Reproduced: P1 claimed at :00 with no run record yet, P2 pending at :60, delivery at :00.1. P1 becomes due at :60 too, 0 s apart. With `claimed_at + 60 s` as a lower bound inside the search, P1 is due at :75.
   It can also exceed the limit of 4. With others due at :20, :35, :50 and :65, P1 at :60 makes five in 60 s. That contradicts two SHALLs in the spec, and task 4.6 would pin the wrong value because it tests the table row by row.
   The gap is short (from the claim to the run record), so it is rare, but a steady sender hits it regularly.
   Required: make it "the smallest time as in (2), and also at least `claimed_at + 60 s`". The wait bound does not change. Give 4.6 a case with a second pipeline near `claimed_at + 60 s`.

3. **Task 4.5 contradicts the new hash-in-log rule.**
   Spec: the hash is barred from log lines "at INFO or above". Design risk: at `LOG_LEVEL=DEBUG` "the token HASH appears". Task 4.5 still requires "token and hash absent from every response, audit row and captured DEBUG log". A real DEBUG capture that includes Slick must fail that test, or the capture has to leave Slick out and prove less than it says.
   The rule itself is acceptable: it matches how other hashed credentials are treated.
   Required: 4.5 asserts the token absent at every level with Slick's loggers included, and the hash absent at INFO and above.

### Non-blocking notes

1. The advisory lock must be its own statement before the read of occupied times. In one statement, three concurrent sessions all got the same due time (`two.txt`, shape B), because the snapshot is older than the lock. Say so in D7a: it is an easy mistake.
2. "Arming twice is harmless: a pending run is not moved" is true only while the run is pending. If one pipeline of a source always fails its evaluation, every tick for 10 minutes also re-arms its healthy siblings, which run about once a minute on unchanged rows. The 4 per 60 s still holds. State it, or let the re-arm retry only the pipelines that failed.
3. Mark `run_armed` by payload id, not by source. Otherwise a slow arm of delivery 1 marks delivery 2 as armed.
4. The privileged pool has 5 connections. `triggerAutoRun` traverses pipelines in parallel, so a ten-pipeline source makes up to five transactions wait on one lock and holds the whole pool meanwhile. Arm a delivery's pipelines one after another.
5. If a dataset write's run is claimed and a delivery lands before its record, and that run is then handed back or rejected, the retry moves to `claimed_at + 60 s`. Today it is the end of the active run or 15 s. It takes two rare events; list it with the exceptions.
6. The "due" bounds are not start times. A lost wake adds up to one tick, and the spacing is measured from the start, so consecutive due times are slightly more than 60 s apart. Give the 4.6 assertions a small tolerance.
7. The Migration Plan lists `armed_by_delivery` but not `run_armed` and its partial index.
