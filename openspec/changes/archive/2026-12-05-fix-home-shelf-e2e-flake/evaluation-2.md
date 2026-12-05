## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: 18652be70db17854eab117ef2e2448c0db52f338. That is a merge of origin/main on top of the fix commit e2fbaefb8.
Base (live-resolved): 3a2db43d132dbd5593a95ce5d3124287b18fdcb6.

The branch-vs-base diff outside `openspec/` is only these five e2e files:
- `hel1633-panel-grid-ready.spec.ts`
- `hel1665-home-phone-stability-dark-summary-first.spec.ts`
- `support/hel1665-home-phone-stability.ts`
- `support/homeBootTimeline.ts`
- `support/homeLoadProbe.ts`

The merge adds nothing to the review surface.

My raw outputs are in the main checkout's `.concertino/scratch/HEL-1850/eval2-*.out`. I ran them from a throwaway detached worktree at HEAD, which I have since removed. Servers ran on 7282/10189 against DB helio_hel1850.

### Cycle-1 change requests

1. **HEL-1633 helper failability is restored. PASS.**
   - `waitForPanelGrid` now starts straight after `goto`, with a bounded timeout of `APP_BOOT_TIMEOUT_MS + 15_000`.
   - The panels-request wait is registered before `goto`. It is bounded and carries a message.
   - That wait sits inside the parallel IIFE and gates only the skeleton-presence and fade checks.

   I re-ran both `waitForPanelGrid` mutants against the fixed spec with no load:
   - (a) Live-items step removed (only "skeleton unmounted" left): **3/3 red**. The assertion "the loading skeleton has unmounted" expected 0 and received 1 (`eval2-mutA-{1,2,3}.out`). In cycle 1 this mutant was green 3/3.
   - (b) Skeleton-unmounted step removed (only "live items" left): **3/3 red**. Expected 3 and received 6 (`eval2-mutB-{1,2,3}.out`).
   - Real helper: 1/1 green (`eval2-fix-unloaded.out`).

   I also re-ran the discriminating comparison under condition (ii): `taskset -c 0`, one worker plus two busy loops, killed by exact PID.
   - Base spec at 3a2db43d1: 1/1 red (`eval2-h1633-base-c2.out`).
   - Fix: 1/1 green (`eval2-h1633-fix-c2.out`).
2. **Dead diagnostic selectors are fixed. PASS.** The new selectors are `section[aria-label="Home"]` and `.home-shelf[aria-label="Loading dashboards"]` (`homeBootTimeline.ts:33-34`).
   - I ran the HEL-1850 spec file under condition (i) (CPUs 0-1, 2 workers plus 2 busy loops) with `HEL1850_TIMELINE=1`: 21 passed.
   - All 6 "data before font" tests logged `home-region`, `shelf-skeleton` and `shelf-item` (6/6 each, `eval2-h1850-fix-c2.out`).
   - Example (1024 light): home-region and shelf-skeleton at 3754 ms, `/api/dashboards` requested at 3787 ms, shelf-item at 4035 ms.
3. **Stale header comment is fixed. PASS.** The comment at `hel1633-panel-grid-ready.spec.ts:7-18` now describes the helper start, the boot-covering timeout, the boot wait being limited to the presence check, and both failability mutants. That matches the code and my runs.
4. **Non-blocking log suggestion is addressed.** `HEL1850-TIMELINE-OK` now logs only when `HEL1850_TIMELINE=1`. The failure path still always prints the timeline.

### Phase 1: Spec Review — PASS
- The HEL-1850 root cause and fix were confirmed in cycle 1: base red 4/21 and fix 21/21 under condition (i). Cycle 2 changes only selectors and logging on that path, and the condition-(i) re-run is green.
- The HEL-1633 fold-in is justified: it has the same mechanism, base red and fix green under condition (ii). It now keeps the spec's own guarantee.
- `evidence-hel1633-fix-green.txt` corrects the cycle-1 "failability untouched" claim, and my runs agree with it.
- Tasks are complete and the scope is unchanged (e2e only). C1-C15 hold, including C12/C15: each guard is failable by mutation, and base red is shown under a named condition.

### Phase 2: Code Review — PASS
- `npm run lint`: exit 0. `npm run format:check`: exit 0. Both were run fresh in WORKTREE_PATH.
- No `frontend/**` or `backend/**` file is in the branch diff, so jest, build and sbt are not triggered.
- All waits are bounded, carry messages and are registered before `goto`.
- The CPU throttle opens no CDP session when unset.
- The largest touched file is 255 lines (`homeLoadProbe.ts`); the 1633 spec is 128. Nothing is near 400.
- The HEL-1850 shelf assertion still has teeth: an empty or failed dashboards response still renders 0 cards and fails.

### Phase 3: UI Review — N/A
No UI-affecting files changed; the diff is e2e only.

### Overall: PASS

### Non-blocking Suggestions
- The workflow-state `DATABASE_URL` still has no database user, and the backend needs one. I ran with `?user=matt` in the URL.
