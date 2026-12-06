## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD 25568fef9b50884f45766fcca151244972e96a8c. Base 8fa37ce768466cb3a49e51a34503a2cbc5633a1a, resolved live.
The new commit 25568fef9 touches `e2e/hel1724-panel-stack-ready.spec.ts` (+13) and the change-dir artifacts. The cycle-1 findings on hel1763 and hel1631 still stand (evaluation-1.md) because that code is unchanged.

### Phase 1: Spec Review — PASS

- **Cycle-1 change request 1 (the hel1724 row in the audit, AC1): resolved.**
  - audit.txt is now one labelled block per spec.
  - hel1724 is marked "weakness: YES (lines 74-75, default 5 s from commit; the 15 s bound is waitForPanelStack only)", with its base result, fix and fix result recorded.
  - hel1562 is now listed as "weakness by reading: yes. Not shown red ... unchanged". That matches design Decision 4.
  - Every `waitUntil: "commit"` user and both named flakes are present.
- **AC2 for hel1724:** evidence-hel1724-base-red.txt (4 failed of 30 under (i), all at line 74) and evidence-hel1724-fix-green.txt (30 of 30 under the same condition) are committed.
- **Task 5.5** is unticked. files-modified.md lists the new spec change and the two evidence files.
- **C12 (red recorded before fix code):** the base-red .txt and the fix landed in the same commit (25568fef9), so C12's literal ordering ("committed as .txt before any fix code") was not followed. I do not treat this as blocking, because the red does not depend on the executor's word:
  - It is a run of the unchanged base commit, which anyone can re-run.
  - I reproduced it independently, and more strongly (below).
  - Commit order would only matter if the red were unverifiable or measured against already-modified code. Neither is true here.
  - The PR should say that the hel1724 red and fix share one commit.

### Phase 2: Code Review — PASS

**Gates** (fresh runs in WORKTREE_PATH, nice -n 19):
- `npm run lint`: exit 0.
- `npm run format:check`: "All matched files use Prettier code style!"
- `npm run typecheck`: exit 0. `tsc --noEmit -p e2e`: exit 0.
- `e2e/hel1724-panel-stack-ready.spec.ts` is 111 lines.

**My own e2e runs.** All used servers started with start-servers.sh, lane DB helio_hel1988, DEV_PORT=7420 BACKEND_PORT=10327 and `--retries=0`, one Playwright run at a time. Condition (i) means two `taskset -c 0,1 nice -n 19 timeout 570 sh -c 'while :; do :; done'` busy loops, PIDs 2395934/2395935 and then 2411125/2411126, killed by exact PID. None were left running (checked with `ps -p`).
- **Base** (detached scratch worktree at 8fa37ce76, removed afterwards): one warm-up run unloaded passed. Then, under (i), `taskset -c 0,1`, `--workers=2 --repeat-each=30`: **29 failed, 1 passed.** All 29 failed at `hel1724-panel-stack-ready.spec.ts:74` with `toBeAttached()` and `Received: <element(s) not found>`, `Timeout: 5000ms`. That is the weakness exactly as predicted, and it reproduces far more readily than the executor's 4 in 30.
- **Fix** (HEAD), same condition, 30 repeats: **30 passed, 0 failed** in 4.2 min.
- **Fix**, unloaded, `--workers=2 --repeat-each=5`: 5 passed.

**Review of the fix (lines 63-86):**
- `page.waitForRequest` matches the exact pathname `/api/dashboards/${dashboardId}/panels`. It is registered before the `commit` goto, bounded at 30 s, and its `.catch` rethrows a named message.
- It is awaited only inside the skeleton branch of the `Promise.all`. `waitForPanelStack(...)` is created as before, straight after commit, so the point the spec measures from has not moved. That was the hel1633 trap HEL-1850 warned about, and it is avoided here.
- A request event fires whether or not the route intercepts it. The route above it holds the response for PANELS_DELAY_MS = 1500 ms, so the skeleton is still mounted when its 5 s checks run.
- The skeleton assertions keep their default 5 s windows, now counted from the app's own boot signal. This matches the ticket's pattern.
- The helper's one-shot reads that catch an early return are unchanged.
- **Not re-run by me:** the executor's mutants of `support/panelGridReady.ts` (3 of 3 red for each documented failure mode). Repeating them would mean editing source, which this role does not do. Structurally the fix cannot affect them, because the helper's start and the post-`Promise.all` reads are untouched.

**Checklist:** DRY (same shape as the hel1631/HEL-1850 waits), readability (the comment explains why), type safety (`error: unknown`), bounded and messaged error handling, no dead code. All pass.

### Phase 3: UI Review — N/A
No changed file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The change is test-only.

### Overall: PASS

### Non-blocking Suggestions
- The PR body should say that the hel1724 base red was committed together with its fix (C12 ordering), and note that the evaluator reproduced it independently on base: 29 of 30 under (i).
- Keep the cycle-1 note in the PR that hel1763's 16x throttle is a stand-in for the CI I/O stall. audit.txt already says so.

Evidence from my runs (not committed): /home/matt/Development/helio/.concertino/scratch/HEL-1988/eval2/ (warm.txt, base-i-30.txt, fix-i-30.txt, fix-unloaded-5.txt).
