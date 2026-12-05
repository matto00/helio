## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: 75091e8905ff5030e33fd773e35378db6df4bf0b. Base (resolved live with `resolve-review-base.sh main origin`): fa79bf151b2c6851fda372d2024aa8f20d5b8e6b, which is `origin/main`.
Raw outputs are in the main checkout's `.concertino/scratch/HEL-1850/sk2-*.out`, with the runner script at `sk2-run.sh`.
- I ran from detached scratch worktrees `sk2-base` (fa79bf151) and `sk2-head` (75091e890). Both were removed afterwards.
- Servers ran on 7282/10189 against DB helio_hel1850 (`?user=matt`). They were started with `start-servers.sh`, passed `assert-phase.sh servers`, and were stopped with `stop-servers.sh`.
- Each busy loop was killed by its exact PID. No stragglers remained afterwards.

### What I verified (with evidence)

- **Diff scope.**
  - `git diff fa79bf151...HEAD` and `git diff origin/main HEAD` both show the same 20 files: 5 e2e files, with everything else under `openspec/changes/fix-home-shelf-e2e-flake/`.
  - The 5 e2e files are `hel1633-panel-grid-ready.spec.ts`, `hel1665-home-phone-stability-dark-summary-first.spec.ts`, `support/hel1665-home-phone-stability.ts`, `support/homeBootTimeline.ts` (new) and `support/homeLoadProbe.ts`.
  - There is no product, backend or config change. The backend files merged in from HEL-1964 are already in `origin/main`, so they do not appear in the diff.
  - `git diff 18652be70 HEAD -- e2e frontend/src` is empty: the e2e code is byte-identical to what round 1 reviewed.
  - Largest touched file: 255 lines (`homeLoadProbe.ts`). None is near the ~400-line limit.

- **HEL-1850 base vs fix under contention.**
  - Condition: CPUs 0-1, `--workers=2`, plus 2 pinned `nice -n 19` busy loops. The full 21-test spec file was run fresh on the current head.
  - Base: `sk2-h1850-base-c1-1.out` had **5 failed / 16 passed**. The failures were 1024/1280/1440 light and 1024/1280 dark, all at line 46: `toHaveCount(4)`, Received 0. That includes the CI variant, 1280x900 light.
  - Base, repeated: `sk2-h1850-base-c1-2.out` had **4 failed / 17 passed**. The base red is stable.
  - Fix: `sk2-h1850-head-c1-{1,2}.out` had **21/21 passed twice**.
  - The cause-specific fix has a base red under a named condition, and the green count sits beside it (C15).

- **HEL-1633 base vs fix under single-CPU contention.**
  - Condition: CPU 0, 1 worker, 2 busy loops.
  - Base: `sk2-h1633-base-c2-{1,2}.out`, **2/2 failed**. The locator was `.crossfade__skeleton .react-grid-item`, with "element(s) not found" after 5000 ms. This is the CI signature of run 47501717636.
  - Fix: `sk2-h1633-head-c2-{1,2}.out`, **2/2 passed** (about 20 s each).

- **The HEL-1633 guard is still failable.**
  - Mutant A removes the live-items step from `waitForPanelGrid`, leaving only the skeleton-unmounted step. I ran it against the fixed spec (scratch copy, restored afterwards; `git status` was clean).
  - Unloaded, it was **red** (`sk2-mutA-nl-1.out`). Under condition (ii) it was also **red**, failing "the loading skeleton has unmounted" with expected 0 (`sk2-mutA-c2-1.out`).
  - So the new boot wait does not hide the vacuous-early-return mutant. The helper still starts straight after `goto`, and only the presence check awaits the panels request.

- **The fix is at the cause, not a disguised timeout bump.**
  - Both fixes register a wait on the app's own precondition before `goto`. For HEL-1850 that is `GET /api/dashboards` answered; for HEL-1633 it is the panels request issued.
  - That wait is bounded at 30 s, and its error message names the stage that was late.
  - The assertion under test keeps its default 5 s window, which now measures the render rather than the dev-server module graph.
  - An empty or failed dashboards response would still render 0 cards, so the test would still fail. The diagnostic timeline only logs; it asserts nothing.
  - This matches design Decision 2(a) and the existing `loadHome` precedent.

- **AC 1: root cause shown with evidence.** `evidence-base-red.txt` records the timeline of a failing run: DOMContentLoaded at about 4.7 s after commit, with `/api/dashboards` requested after the 5 s window. It records the CI trace analysis for HEL-1633 as well. My base reds above reproduce the mechanism.

- **AC 2: 20x local and 5x at 4x CPU.**
  - HEL-1850 20x: scratch `loop20-*.out` shows 20/20 runs with "21 passed".
  - HEL-1850 4x: scratch `final-h1850-thr4-{1b,2..5}.out` shows 5/5 with "21 passed". I also ran one fresh 4x run on the current HEAD, which passed 21/21 (`sk2-h1850-head-thr4-1.out`).
  - HEL-1633: `cr2-loop20-*.out` shows 20/20 passed, and `cr2-thr4-*.out` shows 5/5 passed.
  - Both specs' committed evidence labels these loops NON-DISCRIMINATING and points to the contention comparisons as the real evidence, as C15 requires.

- **Round-1 change request is resolved.**
  - In `evidence-fix-green.txt`, the condition-(i) runs are now labelled "DISCRIMINATING base-versus-fix comparison (NOT task 3.2)".
  - Task 3.2 is now recorded as 5 runs at `HEL1651_CPU_THROTTLE=4` on the final code, with the output files cited, and is labelled NON-DISCRIMINATING with the reason.
  - The base 4-vs-5 count wording is reconciled.

- **AC 3: known flake until fixed.** This is a driver-process item. Tasks 3.6 and design.md say the PR body will state it, and that the C11 list is not changed by this PR.

- **Gates.** On the changed files at HEAD, `npx eslint --max-warnings=0` exited 0 (`sk2-eslint.out`). `npx prettier --check` exited 0 with "All matched files use Prettier code style!" (`sk2-prettier.out`).

- **UI and design review: not applicable.** There is no `frontend/**` change.

- **Mtime disclosure.** The committed claim that the 4x runs were on the final code (after e2fbaefb8) rests on scratch file mtimes (14:08-14:17, after the 13:43 commit). I did not accept that on mtime alone: my own fresh 4x run on 75091e890, whose e2e code is identical to 18652be70, corroborates it. No gate defect.

### Verdict: CONFIRM

### Non-blocking notes
- The HEL-1850 20x unloaded loop (`loop20-*.out`) may predate e2fbaefb8. That commit changed selectors and log output only, and the loop is non-discriminating anyway; the contention comparisons on the current head are the evidence.
- The `DATABASE_URL` in workflow-state still lacks a user, so I ran with `?user=matt`.
