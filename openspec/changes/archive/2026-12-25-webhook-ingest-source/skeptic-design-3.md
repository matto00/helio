## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed commit `1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45` plus the uncommitted change directory (design.md sha256 `d51eb022…`). `prior-reports.sh`: `READY count=2`.
Code facts are from `origin/main`. The core of D7a is right: no interleaving I found starves a pipeline or loses an ARMED delivery.
Three of the ruling's requirements are stated as met but are not met, or only met in part. Each is a small change to the plan.

### What I verified (with evidence)

D7a against the code:
- **Delivery after the claim, before the run record.** `claimed_at = NULL` makes `releaseClaim` and `rearmAfterGuardRejection` miss their token. The executor's snapshot (`pendingWriteGeneration`, read just before admission) then holds either the old generation, so the row survives, or the new one, so the run reads that delivery because the walk starts after the snapshot. Holds.
- **Delivery during the run.** New generation, so `cancelIfGeneration` misses it. Holds. If the run fails nothing is cancelled and the re-armed row stays.
- **Delivery after the run's terminal write, before the release or cancel.** Falls in "claimed, no active run", or in "no row" once the cancel deleted it. Both give the run's start + 60 s or later. Holds.
- **Guard rejection.** Re-armed rows are "pending, unchanged", so the retry-after stays. A delivery between claim and rejection makes the re-arm `Superseded` and the row is due at claim + 60 s. No loss.
- **Stale claim, long run, crash.** A claim older than 300 s is taken again, meets the active run and is handed back. A delivery during a dead claim re-arms the row sooner than the stale path would. No loss.
- **Two instances.** Every step is one statement on one row, and `claimDue` re-checks the row under its lock. The two sub-reads of `pipeline_runs` use the statement snapshot, so they can miss a run inserted in the same instant. That gives "claimed, no active run", the case the table already covers.
- **Wake.** `WakeAt` at the row's real `fire_at` is right. A `Fire` during a pass is queued and re-run by `AutoRunWakeActor`.
- **History.** The last auto-run cannot be pruned inside 60 s: retention keeps 24 h, up to 300 runs. V136 is the index named. V170 is free (highest on `origin/main` is V169).

Probe (own schema on `helio_hel604`, dropped after; the D7a statement and `upsertDebounce` as SQL, on a simulated 1 s clock):
- Deliveries every 2 s for 300 s. With 1 s and 20 s runs, starts are 5, 65, 125, 185, 245, 305. With 90 s runs: 5, 95, 185, 275, 365. The last delivery (300) is read each time.
- Dataset write at t=70, control with no webhook: run due at 75. The same write on a pipeline also fed by a steady webhook: run due at 125. See change request 1.
- SQL and output: `/home/matt/Development/helio/.concertino/runs/HEL-604/evidence/skeptic-design-3/probe.sql` and `probe.txt`.

The "no active token" state is specified, has a scenario and is covered by task 3.3. `openspec validate --strict`: valid.

### Stated selection criterion

For the row store (D1): "a store HEL-606/609/610 extend with no migration of rows" (Goals), applied through the D1 table.
For the token (D2): "A PAT resolves to its user and is then narrowed; a narrowing bug is full account access."
For arming (D7a, new): "30 deliveries a minute against a 5 s window would push it for ever. A delivery therefore arms through its own statement, `armForDelivery`, in the same table with no DDL."

### Prior change requests

- skeptic-design-1.md #1: "**A malformed `Authorization` header writes the live token to the log (breaks C2 and the spec's "no log line" rule).**" — RESOLVED (D4 `ignore-illegal-header-for`; tasks 2.7 and 4.5, real bound server and mutation)
- skeptic-design-1.md #2: "**A column name containing NUL is a 500 (breaks AC3 and "none of these SHALL be a `500`").**" — RESOLVED (D6 refuses U+0000 and unpaired surrogates in names and values; task 4.2 gives `422` for each position)
- skeptic-design-1.md #3: "**D5 step 5 uses the wrong gate call, so a database fault tells a valid sender its token is bad.**" — RESOLVED (D5 uses `decide`, `None` is `503`; task 4.1 has both cases and the `isOn` mutation)
- skeptic-design-1.md #4: "**Preview has no memory bound in the design.**" — RESOLVED (D9 reads through `loadRowsWithStats`, 10 rows, busy `503`; task 4.2 full pool)
- skeptic-design-2.md: CONFIRM, no change requests. Its notes 1, 3 and 4 are now in tasks 2.5 and 2.8.

### Criterion drift

D1 and D2: unchanged. D7a is a new decision, so no earlier criterion exists for it. Its ground replaces round 2's plain reuse of the dataset trigger: `refinement`, required by the driver ruling and supported by the code (`GREATEST` in `upsertDebounce`).

### Verdict: REFUTE

### Change Requests

1. **Dataset writes do not "behave as today" on a pipeline that also reads a webhook source.**
   D7a says "`upsertDebounce` is not edited, so dataset writes behave as today", and the spec says dataset writes keep their behaviour unchanged. But a delivery can now leave a row pending up to 60 s ahead, and `upsertDebounce` takes `GREATEST(current, now + 5 s)`. Reproduced: a dataset write at t=70 has its run due at 125 instead of 75. A form submit that refreshes a dashboard in about 5 s today can take a minute. D7a discloses only the opposite effect.
   The wake breaks too. `upsertDebounce` tells the listener `now + 5 s`, which replaces the pipeline's single timer. That wake claims nothing, and the timer for the real `fire_at` is gone, so the run waits for the 30 s tick.
   Required: keep the 5 s, or get the driver's explicit acceptance and state the exception in D7a and the spec. One way to keep it: V170 adds a boolean to the debounce row that marks it as armed only by deliveries. `upsertDebounce` clears it, and uses its own `fire_at` instead of `GREATEST` when it was set. Rows without a delivery then behave exactly as now, and an earlier run never breaks a delivery's bound. Either way, add a test to 4.6 with one pipeline that reads both a dataset and a webhook source.

2. **One steady sender can still use up the owner's whole run budget.**
   The ruling's limit is 10 runs per 60 s over all pipelines and triggers. D7a limits each pipeline, not the owner. One source read by ten auto-runnable pipelines takes all 10, every minute, and nothing caps pipelines per source. Beyond ten, the refused rows are all re-armed for the next window's start, and a delivery resets `guard_retry_count`, so they are never dropped. They compete with the owner's own manual and scheduled runs, which then get `429`, for as long as the sender posts. D7a admits "ten can use it all", which is the outcome the ruling excludes.
   Required: a bound per owner, with the resulting maximum wait stated. For example, spacing = 60 s × ceil(K / S), where K is the owner's pipelines that read a webhook source and S is the share deliveries may use (say 5). Or get the driver's explicit acceptance of the ten-pipeline case, and record it. Add a test with more pipelines than the share.

3. **"The last delivery is always read by a run" has a third exception that is not stated.**
   D7 arms after the commit and does not await it, and a failure is only logged (`evaluateOne` recovers). If the instance stops in between (every deploy or scale-in is a chance), or the arm's database call fails, no row exists and nothing arms it later. For a sender's LAST delivery the dashboards then stay stale without a signal. D7a and the spec both list only the guard's retries and the verdict as exceptions.
   Required: close it or state it. Stating it means naming this case in D7a and in the spec requirement, as the accepted best-effort behaviour dataset writes already have, plus a test that a failed arm leaves the delivery stored and is logged. Closing it means a durable record made in the write transaction that a later tick picks up.

### Non-blocking notes

- The 60 s can come out slightly short. In the "claimed, no active run yet" case the base is `claimed_at`, which precedes the run's `started_at` by the fire-time evaluation (and, on the tick, by the reap). The spec says runs "start at least 60 seconds apart". Give a small tolerance there, or the 4.6 assertion can flake.
- "Claimed, and the pipeline has an active run" does not say whose run. If a MANUAL run starts between the claim and the claimed run's own record, a delivery gets `now + 5 s` and two auto-runs can start under 60 s apart (probe: `claimed_manual_overlap`). Applying `claimed_at + 60 s` unless the active run is an `auto-run` closes it.
- Spec scenario "A delivery during the claimed run" says "due 60 seconds after the claimed run's start". For a run longer than 55 s it is `now + 5 s`, as D7a says. Word it as "the later of".
- Limit the last-auto-run read to `started_at > now - spacing`. An unbounded "latest auto-run" read walks every run of a pipeline that has none, and dry runs are never pruned.
- `now` for `armForDelivery` should be taken when the statement runs, not before the verdict evaluation.
- proposal.md still says "an accepted post counts as a dataset write"; D7a makes that untrue.
