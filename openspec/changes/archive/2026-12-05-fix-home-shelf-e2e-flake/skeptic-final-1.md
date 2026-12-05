## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 18652be70db17854eab117ef2e2448c0db52f338. Base (resolved live with `resolve-review-base.sh`): 3a2db43d132dbd5593a95ce5d3124287b18fdcb6.
Raw outputs: main checkout `.concertino/scratch/HEL-1850/sk-*.out`. I ran them from detached scratch worktrees at base and HEAD, both removed afterwards. Servers ran on 7282/10189 with DB helio_hel1850 and were stopped with `stop-servers.sh`. Each busy loop was killed by its exact PID.

### What I verified (with evidence)

- **Diff scope.** Outside `openspec/`, the diff touches only five e2e files: the two specs, `support/hel1665-home-phone-stability.ts`, the new `support/homeBootTimeline.ts` (79 lines) and `support/homeLoadProbe.ts`. There is no frontend, backend or config change, so the app under test is identical at base and HEAD. `cpuThrottle.ts` already exists at base (from HEL-1651).

- **HEL-1850 base vs fix, condition (i).** Setup: CPUs 0-1, 2 workers plus 2 pinned busy loops, full spec file.
  - Base: **4 failed / 17 passed** (`sk-h1850-base-c1-1.out`). The failures were 1024 and 1280 in both light and dark, at line 46: `toHaveCount(4)` received 0. That is the CI signature, including the 1280x900 light variant.
  - Fix: **21/21** twice (`sk-h1850-head-c1-{1,2}.out`).
  - This reproduces the executor's 15 failures in 3 base runs against 0 in 5 fix runs.

- **HEL-1850 mutation.** I replaced the post-goto wait with `void answered.catch(() => undefined)` under the same condition: **5 failed / 16 passed** (`sk-h1850-mut-c1-1.out`).
  - The failure-path timeline printed and named the stages. In 1024 light, DOMContentLoaded came at 4297 ms after commit, `/api/dashboards` was requested at 4631 ms and the first shelf item appeared at 4867 ms, so the boot eats the 5 s window.
  - This supports root cause (a)/(b): app boot under the unbundled dev server's module graph. It does not support (c) an empty response or (d) a failed one.

- **HEL-1633 base vs fix, condition (ii).** Setup: CPU 0, 1 worker plus 2 busy loops.
  - Base: **2/2 red** (`sk-h1633-base-c2-{1,2}.out`). The failure is `.crossfade__skeleton .react-grid-item` toBeAttached, element not found, 5000 ms, the same as CI run 47501717636.
  - Fix: **2/2 green** (`sk-h1633-head-c2-{1,2}.out`).

- **Both `waitForPanelGrid` mutants against the fixed spec** (scratch copy only, restored afterwards).
  - A, only the skeleton-unmounted step: **red** with no load and **red** under condition (ii). The message was "the loading skeleton has unmounted", expected 0, received 1.
  - B, only the live-items step: **red** with no load and **red** under condition (ii). The message was "no skeleton stub is left among the grid items", expected 3, received 6.
  - Files: `sk-mutA-{nl,c2}-1.out` and `sk-mutB-{nl,c2}-1.out`.
  - Mutant A going red under contention matters. It shows the boot wait did not make the helper's vacuous early return invisible: the helper still starts straight after `goto` (spec lines 98-99), and only the presence check awaits the panels request.

- **4x CPU slowdown, HEL-1850 spec at HEAD:** `HEL1651_CPU_THROTTLE=4`, 21/21 passed (`sk-h1850-head-thr4-1.out`).

- **Is the fix at the cause, or a disguised timeout bump? It is at the cause.**
  - The cause is that the spec's first assertion is timed from navigation commit, so the app boot is spent inside the 5 s window.
  - Both fixes register a wait on the app's own precondition (`GET /api/dashboards` answered, or the panels request issued) before `goto`. That wait is bounded at 30 s and its message names what was late.
  - The assertion under test then keeps its default 5 s window, which now measures the render.
  - An empty or failed dashboards response still renders 0 cards and fails.
  - This matches design Decision 2(a) and the `loadHome` precedent. The diagnostic timeline does not change any assertion.

- **Gates.** The evaluator's pasted `eval2-lint.out` (eslint `--max-warnings=0`, no output) and `eval2-fmt.out` ("All matched files use Prettier code style!") are fresh for HEAD. The diff is e2e only.

- **No UI change**, so no design review applies.

### Verdict: REFUTE

### Change Requests

1. **The HEL-1850 "5x at 4x CPU slowdown" AC is mis-recorded in the committed evidence, and its loop is not labelled non-discriminating.**
   - `evidence-fix-green.txt` line 9 maps task 3.2 ("5 runs under 4x CPU slowdown", the AC's second half) to the condition-(i) contention runs: `fix : run1..run5 21 passed ... [3.2: 5 runs under contention]`. Contention runs are not the AC's 4x CPU slowdown.
   - The real 4x runs for this spec exist only in scratch (`h1850-throttle4-{1..5}.out`, 21 passed each) and appear in no committed file.
   - Unlike `evidence-hel1633-fix-green.txt`, nothing says that this loop is non-discriminating. The base spec has no throttle hook, so it cannot run at 4x, and the CDP throttle slows only the renderer.
   - Fix `evidence-fix-green.txt` so that:
     - (a) the condition-(i) 5 runs are labelled as the discriminating comparison, not as 3.2;
     - (b) a 3.2 entry records 5 runs of `e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts` at `HEL1651_CPU_THROTTLE=4`, `--workers=2`, `nice -n 19`, on the final code. Re-run them if the scratch runs predate e2fbaefb8, and cite the output files;
     - (c) that loop is labelled NON-DISCRIMINATING, with the reason.
   - The PR body must carry the same labels for both specs. C15 makes green loops count only beside a base comparison, and as committed now the PR would present this AC as met by a different condition.
   - This is an evidence-record fix only. No code change is requested.

### Non-blocking notes
- `evaluation-2.md` cites "base red 4/21" for cycle 1, while `evidence-base-red.txt` records 5 of 21 per run. Both are consistent with my 4 of 21; this is a wording nit only.
- AC3 (known flake until fixed) is a driver-process item. Per tasks 3.6, the PR body must state it.
- The workflow-state `DATABASE_URL` lacks a user. I ran with `?user=matt`, as the evaluator did.
