## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: e0e0a37aed15cc47f30d87589ae1b005feef6c5a. The live-resolved base is 1173de3a4. Cycle-2 work is in c5f8f56b6, plus a merge from main.

The owner's ruling is confirmed from the source. /home/matt/Development/helio/.concertino/runs/HEL-2151/events.jsonl line 27 holds `escalation.answered`, `answer: "amend-c15"`, `answer_source: "human"`. The C15 amendment is in three places: tasks.md [C15], design.md D5a (amendment block naming HEL-2158) and the PR #1499 body (HEL-2158 at line 17).

### Phase 1: Spec Review — PASS
- **Amended C15 ("no share-view stall fails a test", with teeth)**: PASS.
  - The post-fix CI probe (run 49431857605) had 2 stalls, both recovered, and 0 test failures in 660 opens. If the per-open failure rate were still 1%, a clean run that long would have probability 0.99^660 ≈ 0.13%.
  - *Double stall fails in bound*: evidence/mutation-cycle2-double-and-late-stdout.txt shows it fails in 14 s with `attempt 2 of 2`. Test duration 19.1 s.
  - *Retry is single*: the same run asserts `contextsOpened: 2`.
  - *Late stall fails*: a stall after the responsiveness check fails in 15 s through `bounded` with `... stopped answering mid-test`. Test duration 20.3 s, not the 90 s timeout.
  - *No timeout raised*: `test.setTimeout` is 90 s in both specs, down from 180 s.
- **Task 2.5 and the new task 2.6**: their wording matches the amended C15 and the evidence.
- **Cycle-1 CR1-CR4**: all addressed in measurements.md.
  - CR1: the hypothesis labels now match design.md.
  - CR2: the filtered CI lines and the share-token replacement are disclosed.
  - CR3: I re-counted the native-capture claim against the evidence and it is correct.
    - ci-hits-run49417662063.txt: 8 hits, 7 with `WaitForProtectedSequenceCompletion`, 1 with `DirectlyUpdateScrollOffsetTransform`.
    - ci-hits-run49427694105.txt: 12 hits, 7 with the stack, 3 with `DirectlyUpdate...`.
    - Totals: 14 captures, 4 with `DirectlyUpdate...`. The two pre-gdb runs have 11 hits between them (7 + 4).
  - CR4: the C9 disclosure is present.
- **AC1, AC2, AC3**: unchanged since cycle 1, where they passed.
- **AC4**: see Phase 2; I re-measured it myself.
- **Scope**: only the two specs, the share-view helper and the change artifacts changed.

### Phase 2: Code Review — PASS
Gates, run fresh in WORKTREE_PATH:
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- `tsc --noEmit -p e2e/tsconfig.json`: exit 0.
- `check-e2e-evidence-paths.mjs`: clean, 469 files.
- Not triggered: nothing under `frontend/**` or `backend/**` changed.

Code checks:
- **`bounded()` (hel2029-share-view.ts)**: it races the call against a 15 s timer that **rejects**. It does not retry, so a stall here fails the test and is not hidden. It clears its timer in `finally` and attaches a no-op catch to the abandoned promise, so the abandoned call cannot raise an unhandled rejection. The default `expect` timeout is under 15 s, so a real assertion failure still surfaces as its own error, not as a stall.
- **Every post-open traced call is now bounded**:
  - color-kind: the paint evaluate.
  - editor-share: the scrim expect and the paint evaluate.
  - Screenshots go through `shareScreenshot`, which already had a responsiveness check.
- **`HEL2151-STALL`**: one JSON line per recovered stall, printed only on the retry path, as claimed.
- **Probe files**: none left in the tree. The only `hel2151` files are the two archived mutation specs, stored as `.txt` under evidence/.
- **Hook on the final work commit**: the message of c5f8f56b6 has no "hook bypassed" note, unlike the probe commits. Git does not record whether a hook ran, so I cannot prove it did. What I can show is that the checks the hook runs on these files pass at HEAD (above).

AC4 runtime: I ran paired A/B runs at `--repeat-each=10 --workers=2` under `nice -n 19`. A is a detached worktree at the cycle-1 head (ea277ca85), removed afterwards. B is the cycle-2 head. Both used the same servers and the same lane DB, back to back. The machine was shared with other lanes (load average 7-17), so runtimes are only comparable within a pair.

| spec | A: cycle-1 code | B: cycle-2 code | load (1-min) |
|---|---|---|---|
| editor-share (60) | 60 passed, 4.1 min | 60 passed, 3.9 min | 7.3 / 7.0 |
| color-kind (40) | 40 passed, 4.3 min | 40 passed, 4.5 min | 16.7 / 8.4 |

An earlier B run of editor-share under heavier load took 4.6 min. The differences sit inside load noise, and `bounded` adds no waits. That fits the executor's view that its 4.9/6.0 min figures were load, not cost. No `HEL2151-STALL` line appeared in any local run. PR CI for e0e0a37ae was still queued when I checked; I inspected it and did not rerun anything.

### Phase 3: UI Review — N/A
No trigger path changed: only `e2e/**` and `openspec/changes/**`. I started the servers only for the AC4 runs and stopped them with stop-servers.sh.

### Overall: PASS

### Non-blocking Suggestions
- The cycle-2 AC4 runtimes the executor recorded in measurements.md (4.9/6.0 min) are attributed to load without evidence. The paired runs above settle it; consider citing them, or the CI shard timings once e0e0a37ae finishes.
- When `bounded` fires, the stalled context is not closed. In the mutation runs this did not delay the test end (about 20 s); it only matters for a rare real late stall.
- Carried over from cycle 1: `closeQuietly` can leave a deadlocked context alive. The scroll window's 100 ms tail would miss a paint cost deferred longer than that.
