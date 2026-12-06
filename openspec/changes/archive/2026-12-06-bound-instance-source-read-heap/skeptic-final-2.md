## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD d97284bc9b15d75f1c13706c4348deadf36512f9, which is e90861030 plus a clean merge of origin/main 74500902e. I resolved the review base live with `resolve-review-base.sh`: 74500902eeabe44a9c37c364fdc9b545434f459a. The change is backend only, so the UI review is N/A.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Code since round 1:** `git diff 790e434f6 e90861030 -- backend/src/main` contains only two changes:
  - the `drop` re-walk in `WeightedReadPool` (DefaultReadPools.scala:45-51);
  - `SourceRowsFairnessMillis` changed from 1000L to 10000L (SourceReadLimits.scala).

  The merge of origin/main brings in nothing in this area.

  **No new busy path:** the re-walk only grants. `release(0L)` frees nothing and runs the same walk `release` already runs.

  **Lock order still safe:** I checked the new re-entrant case. That is the zero-wait `drop` inside `acquire`, called under the caller's `hold.lock`, which grants another unit's waiter whose parasitic callback takes that unit's lock. A unit with a pending waiter never holds its own lock while it takes `pool.lock`: `claim` throws on a second claim, and `grow` and `accountEnded` need a granted claim. So no cycle is possible.
- **CR1 (the queue is re-walked when an aged waiter leaves) is fixed:**
  - I re-ran my unchanged round-1 `FairLeaveProbe` against classes that sbt compiled at this HEAD. The stranded small claim is now granted the moment the aged waiter leaves: `Success(true)` after 607 ms, with `waiting=0`. On 790e434f6 it ended `Success(false)` after 6,005 ms. Evidence: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1987/evidence/.concertino/scratch/HEL-1987/skeptic/final2/cr1-probe-rerun.txt`.
  - Two `SourceRowsPoolSpec` cases pin the fix, one for timeout and one for cancel through close. Their red run on 790e434f6 is recorded in `evidence/final1-fairness-leave-and-workload-i.txt`, together with mutation W1.
- **Ruling C4 (option 2) is implemented:**
  - `SourceRowsFairnessMillis = 10000L`. `SourceRowsPool.shared` is built with it, and HEL-1961's pools keep fairness off.
  - Both are pinned by "carry the ruled limits" and by the new case "not treat a waiter as aged before the ruled 10 s threshold". Their red run at 1,000 ms is in `evidence/final2-fairness-10s.txt`.
- **Sixth-mode numbers reproduced independently:** I ran `SourceRowsFairnessWorkloadSpec` scenario b on the shared constants myself, with the real clock. Result: 89 small claims, 69 granted, **20 refused** (arrivals 10,501-20,000 ms), maximum wait 9,513 ms. The large claim was refused at 30,013 ms, and the pool was at 0 MB at the end. This matches measurements.md, D9 (ix) and D12 exactly, and differs from the 38/89 measured at 1,000 ms. Evidence: `ref=/home/matt/Development/helio/.concertino/runs/HEL-1987/evidence/.concertino/scratch/HEL-1987/skeptic/final2/workload-i.txt`.
- **Docs match rulings C1-C4.** I read every changed section:
  - **design D9:** (viii) is the fifth mode and (ix) is the sixth, both marked ruled.
  - **D12:** the 10:03Z ruling C item and the 17:29Z option-2 item are present. D12.1-5 are unchanged: 352 MB, 7.1 KiB/row SQL, the three-term CSV estimator, 10 s request and 30 s background waits, and the four modes.
  - **spec.md:** the requirement names the 10 s threshold, the sixth mode and the re-check on leave. The fairness scenario matches. A fifth-mode scenario is present.
  - **measurements.md:** it has an AFTER row at the ruled value.
  - **CLAUDE.md:** it says 10,000 ms, owner-ruled, and "Six accepted busy modes".
  - `openspec validate`: valid.
- **CR3 (CLAUDE.md) is fixed:**
  - (a) The fairness text is now true, including the re-check on leave and the sixth mode.
  - (b) It now says that REST source preview and infer take NO rows claim and are covered by the parse pools only.
  - (c) The citation uses the archive form, `openspec/changes/archive/2026-12-06-bound-instance-source-read-heap/measurements.md`.
  - (d) "below" now reads "above".
  - The `SqlRowReader.aborts` pool is described accurately ("not bounded in size").
- **Gates, re-run by me on the lane DB** (`nice -n 19 sbt -J-Xmx3g`, lane DB helio_hel1987, one shard at a time):
  - `SourceRowsPoolSpec`, `SourceRowsDeadlockSpec`, `SourceRowsGroupAllotmentSpec` and `SourceRowsFairnessWorkloadSpec` (b): 36 passed, 0 failed.
  - `*SourceRows*`, `*SqlRowReaderSpec`, `*DefaultReadPools*`, `*LargeReadGate*` and `*SourceReadRefusalSpec`: 109 passed, 0 failed, 8 canceled (the gated measurement specs).
  - `*RowCap*`, `*DefaultRead*`, `*SqlRead*`, `*SourceReadLimit*`, `*ProposalReadLimitStatusSpec`, `*InProcessExecutionBackend*` and `*SourceSample*`: 209 passed, 0 failed, 2 canceled.
  - Every shard printed `hel1468-guard failed=0`.
  - `npm run check:scala-quality`: clean.
  - Worktree: clean.
- **File length (fix-in-PR rule):** no file this PR creates or grows passes 400 lines. The largest are `RestApiConnectorDriver.scala` (381) and `SqlConnectorDriver.scala` (377); `SourceRowsPool.scala` is 251.
- **AC1-AC4:** AC1-AC3 were accepted in round 1 and the bound code is unchanged since. AC4 asks that every new busy mode be owner-ruled before shipping: all six named modes now carry recorded rulings (D12.5, ruling C, ruling option 2, all three recorded as `escalation.answered` in events.jsonl).
- **New or undocumented behaviour:** I looked specifically for a seventh mode and found none.
  - **Request-bound large claims are never aged:** because the threshold now equals the 10 s request bound, a request-bound claim times out at the moment it would age. Only background claims (30 s) are ever aged. So a request-bound large claim, such as a manual run's group claim, gets no protection from a dense trickle of small claims. It is refused busy at its 10 s bound if the pool never frees enough.
  - I judge this not new, for two reasons. The owner's escalation text stated it: "a large claim only holds back newcomers after it has waited as long as any HTTP request can". And it is the core accepted behaviour, the pool stays full past the bound, which is already accepted as modes (i-a)/(i-b). D9 (iv) still says "starvation is mitigated by D5's fairness", so the PR body should state the residual plainly (see notes).

### Verdict: CONFIRM

### Non-blocking notes

- `SourceRowsFairnessWorkloadSpec` hard-codes "1,000 ms fairness" in its doc comment (line 15) and prints the literal text "fairness 1000 ms" in its evidence line (line 69), whatever `fairnessMs` was used. My own run at 10,000 ms printed "fairness 1000 ms". The numbers are right, and the executor disclosed the problem, but the line is false evidence text for any future re-run. Printing `$fairnessMs` is a two-token fix worth folding in before merge.
- design.md D12 still carries the superseded sentence "`SourceRowsFairnessMillis` stays at its 1,000 ms candidate (not ruled...)" at line 396. The 17:29Z item below it supersedes it, and the item was kept verbatim on purpose, but a "(superseded below)" marker would avoid misreading.
- The PR body should state:
  - all six modes;
  - that request-bound claims never age, so they get no starvation protection (see above);
  - the D8 residuals (per-run walks, pre-read raw input, the PDF true-up, the sample cut, and HEL-1961's 30 s waits against Pekko's 20 s request timeout);
  - that tasks 2.6, 2.8 and 5.4 are only partly met, as round 1 noted and accepted.
- At archive time, check that the date in the CLAUDE.md citation (`2026-12-06-...`) matches the directory the archive actually creates.
