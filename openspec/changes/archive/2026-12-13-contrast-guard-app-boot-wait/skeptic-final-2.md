## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD 4bfd21fec352aac7bf66310b42605b2366dc156b. I resolved the base live with resolve-review-base.sh:
58a38e251, which is origin/main and is already merged at bc573ee2c. Round 1 (skeptic-final-1.md) reviewed
566f22375. The only new commit since then is 4bfd21fec.

### What I verified (with evidence)

- **Setup and constraints.**
  - Spawn guard: assert-cwd.sh READY.
  - I read driver-constraints.md in full.
  - I read no .env or .concertino.env file and ran no pgrep, pkill or env dump.
  - I added no CPU load and ran one Playwright batch at `--workers=2` under nice -n 19, with the lane DATABASE_URL
    exported in the same command as start-servers.sh and as the Playwright run.
- **The diff, read in full.**
  - 6 e2e files changed. Each changed file is at most 216 lines. No product code changed.
  - New: `e2e/support/appBootWait.ts` (28 lines) and `e2e/hel2111-contrast-guard-boot-wait.spec.ts` (38 lines).
  - One-line call-site swaps in `routes.ts:41`, `state-surface-contrast-guard-narrow.ts:98` and `cell.ts:141`.
  - Round 1's CR1 is addressed: `state-surface-contrast-guard-overlays-chrome.spec.ts:45` and `:130` now call
    `gotoAndAwaitAppBoot`, and the `data-theme` assertions that follow keep their default windows.
- **Round 1 CR1 is resolved, and no sibling of the same shape remains.**
  - Guard files I enumerated:
    - `ls e2e | grep contrast`: the routes-dense, routes-light, narrow-390, narrow-1100-768, overlays-chrome and
      hovered-ancestor specs.
    - Support: `state-surface-contrast-guard.ts`, `-narrow.ts`, and `state-surface-contrast-guard/*.ts`.
  - I ran
    `grep -rn 'goto(\|data-theme\|data-type-style\|reload(\|assertTypeStyleActive'` over all of them.
  - Every `data-theme` assertion (overlays-chrome :46 and :131, narrow.ts :99, routes.ts :42) follows a
    `gotoAndAwaitAppBoot`.
  - The only `data-type-style` read (`assertTypeStyleActive`, cell.ts:142) follows one too.
  - The spec files for routes, narrow and hovered-ancestor contain no `goto` of their own. They go through the helpers.
  - The bare `goto`s left in overlays-chrome (:48-63, :84, :99) assert content visibility, not `data-theme`. D4 excludes
    them by name, with a reason.
  - `hel1582-...-state-contrast.spec.ts` is HEL-2112's surface and uses `registerAndLogin`. It is out of scope by the
    driver brief.
  - D4 scopes out `focus-presence-guard.spec.ts:275-276` as a different guard that the ticket does not name. I agree:
    the ticket names only the state-surface contrast guard.
- **The signal is right. I re-derived it from the code.**
  - `frontend/app.html` sets no `data-theme`. Its only boot hook is the `main.tsx` module tag at :69.
  - `App.tsx:338-347` dispatches `rehydrateAuth()` once per document. The dispatch is ref-deduped. It is skipped only
    on the public viewer path, which the guard never visits.
  - `authSlice.ts:64` calls `GET /api/auth/me` unconditionally.
  - The probe timeline agrees: theme set at 1639 ms, request at 1641 ms.
  - The helper registers the wait before `goto`, has a 30 s bound, and fails with a message naming the late stage. A
    rejection before the wait is awaited is swallowed, so a failed `goto` does not surface as an unhandled rejection.
- **The forced-slow guard meets C1.**
  - Its entry module is imported 7 s after `load`, so `goto` cannot absorb the delay.
  - The red is deterministic: nothing but React can set the theme, and React has not run within the 5 s window. That
    rests on the `app.html` finding above.
  - The evaluator pasted the red output. It shows the 5000 ms `toHaveAttribute` timing out (`unexpected value "null"`),
    not a goto or test timeout.
  - Mutation (a) is red. Mutation (b) is dropped, and the reason recorded in `evidence-guard-red.txt` is sound: on a
    normal boot `auth/me` is issued after `load`, so registering late is a race, not a deterministic miss.
- **Gates, re-run by me at HEAD.**
  - `prettier --check` on the 6 e2e files: clean.
  - `eslint --max-warnings 0`: exit 0.
  - `npm run check:e2e-types`: exit 0.
  - `check:e2e-user-cleanup`: clean.
  - `check:e2e-evidence-paths`: clean.
  - Playwright, dev project, `--workers=2`, the forced-slow spec plus overlays-chrome: `5 passed (59.2s)`. The
    forced-slow test took 10.3 s, so the boot wait absorbed the 7 s delay.
  - Run with `DEV_PORT=7543` and `BACKEND_PORT=10450`. Throwaway users were deleted (4).
- **Acceptance criteria.**
  - **AC1 (reproduce): NOT reproduced, reported honestly.**
    - 72 base cell executions under the CDP throttle (rates 6, 10 and 14) and under capped host load: 0 timeouts.
    - The driver brief's explicit fallback was followed: reasoning plus a forced-slow-boot test.
    - The HEL-2099 late stage is marked unidentified. Nothing claims more than the evidence shows.
  - **AC2 (wait on the real readiness signal): met.** Every contrast-guard site that asserts `data-theme` or
    `data-type-style` after a navigation now waits on the `auth/me` boot signal (grep above).
  - **AC3 (repeated green runs):** 21 runs (168 cells) under capped load, correctly labelled non-discriminating. Every
    guard spec file is green once. I re-ran overlays-chrome and the forced-slow spec green.
- **No UI change**, so the design review in step 4 does not apply.
- **Housekeeping.** stop-servers.sh reported `STOPPED ports=7543,10450`, and `ss -ltn` shows both ports free. I
  created no scratch worktree and left no process running.

### Verdict: CONFIRM

### Non-blocking notes

- **Follow-up candidate.** The remaining bare `goto` plus default-window visibility checks in the overlays cell
  (`/sources`, `/pipelines`, `/connectors`, `/chat`, `/settings`, `/dashboards`) and `newCell`'s dashboard-button
  check still spend one default 5 s window on a cold document boot plus a data fetch.
  - They are not the cited `data-theme` defect, and D4 states this plainly.
  - If boot lateness is the real cause of HEL-2099, these windows are exposed to it too. If the flake ever moves there,
    the same helper fits.
- **Follow-up candidate.** `e2e/focus-presence-guard.spec.ts:275-276` has the same plain-goto-then-`data-theme` shape,
  as D4 notes.
- **Follow-up candidate (round 1's note).** Call-site coverage is still held only by review. A small static check would
  prevent a regression like CR1.
- **Gate defect check.** No report in this chain relies on mtime-ordered evidence, so nothing applies.
