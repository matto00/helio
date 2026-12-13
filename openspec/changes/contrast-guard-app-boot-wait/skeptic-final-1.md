## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 566f22375896c8d53bcf6ee0527c10bd716371e2. Base resolved live with resolve-review-base.sh:
58a38e251. Commits: becae6de1 (red), e43bfad3a (fix), bc573ee2c (merge main), 566f22375 (45 s timeout, evidence wording).

### What I verified (with evidence)

- Spawn guard: assert-cwd.sh READY. Driver constraints read in full. I read no .env or .concertino.env file, used no
  pgrep or pkill, added no CPU load, and ran one Playwright batch at 2 workers under nice -n 19 with the lane
  DATABASE_URL exported in the same command.
- Diff: 5 e2e files (new `e2e/support/appBootWait.ts` at 28 lines, new `e2e/hel2111-contrast-guard-boot-wait.spec.ts`
  at 38 lines, and a 1-line call-site swap in each of `routes.ts:41`, `state-surface-contrast-guard-narrow.ts:98` and
  `cell.ts:141`), plus change-dir artifacts. No product code changed. No file is over 400 lines.
- The signal is right. I read the code:
  - `main.tsx` mounts `ThemeProvider > OverlayProvider > App` with no Suspense above `App`.
  - `App.tsx:338-347` dispatches `rehydrateAuth()` once per document.
  - `ThemeProvider.tsx:107-111` sets `dataset.theme` in a passive effect.
  - Both run in the same first-commit effect flush. The child effect (`App`) runs first, but axios sends the XHR on a
    later microtask, so the theme is already set when the request goes out.
  - `getMeRequest` is the only caller of `GET /api/auth/me` (grep of `frontend/src`). Nothing polls it, so a request
    left over from the previous page cannot satisfy a wait registered for the next navigation.
  - The probe timeline agrees: theme at 1639 ms, request at 1641 ms.
- The forced-slow test does what it claims:
  - The inline module adds its `load` listener before `load` (module scripts run before DOMContentLoaded). It imports
    `main.tsx` 7 s after `load`, so `goto` resolves well before React can commit, and C1's mechanism requirement holds.
  - My run at HEAD (`--workers=2 --repeat-each=2`): `2 passed (10.9s)`, about 10.3 s each.
  - I did not re-run the red myself. The evaluator re-ran it on becae6de1 and pasted the output, which is unambiguous:
    `toHaveAttribute ... Timeout: 5000ms`, with `unexpected value "null"`. The red is deterministic by construction.
- Gates, run by me at HEAD:
  - `prettier --check` on the 5 e2e files: exit 0.
  - `npm run check:e2e-types`: exit 0.
  - `eslint --max-warnings 0` on the 5 files: exit 0.
- AC1 (reproduce): NOT met, and reported honestly.
  - Runs: 72 base cell executions under the CDP throttle (rates 6, 10 and 14) and capped host load. 0 timeouts.
  - The driver brief's stated fallback (reasoning plus a forced-slow test) was followed, and the HEL-2099 late stage is
    marked unidentified.
  - I checked `.concertino/runs/HEL-2099/evidence/scratch/cycle2.json`: the recorded failures are at
    `state-surface-contrast-guard-narrow.ts:98`, which matches the ticket.
- AC3: 21 runs = 168 cells green under load, correctly labelled non-discriminating.
- AC2 (make the cells wait on the readiness signal): NOT fully met. See CR1.
  - `grep -rn "goto(\|data-theme" e2e/state-surface-contrast-guard*.spec.ts e2e/support/state-surface-contrast-guard*`
    at HEAD shows the identical old pattern still in the guard: a plain `page.goto`, then the default 5 s
    `toHaveAttribute("data-theme", theme)`. It appears at:
    - `e2e/state-surface-contrast-guard-overlays-chrome.spec.ts:44-45`, the overlays cell's second navigation,
      `/dashboards`, right after `newCell`;
    - `e2e/state-surface-contrast-guard-overlays-chrome.spec.ts:129-130`, the chrome cell, the same shape.
  - That is the "second navigation, data-theme null from the first poll" shape of the HEL-2099 failures, in 4 more
    cells (2 cells x 2 themes).
  - proposal.md's Impact section lists overlays-chrome as a guard spec that uses the guard. Design D4's reason for
    including `newCell` was that "leaving [a sibling boot window] would move the flake". The same reason applies here,
    but the file was never enumerated. Neither design skeptic nor the evaluator caught it.
  - This is a gap in coverage, not a deliberate scope cut: no artifact rules it out, and it is not HEL-2110 or HEL-2112
    scope.

### Verdict: REFUTE

### Change Requests

1. `e2e/state-surface-contrast-guard-overlays-chrome.spec.ts:44` and `:129`: replace `await page.goto("/dashboards");`
   with `await gotoAndAwaitAppBoot(page, "/dashboards");` (import from `./support/appBootWait`). Keep the following
   `data-theme` assertions on their default window. This makes the fix cover every contrast-guard cell that asserts
   `data-theme` after a navigation, which is what AC2 says.
   - Optional: the same cell's later bare `goto`s (`/sources`, `/pipelines`, ...) are gated on content visibility,
     not `data-theme`, so they are not this defect. Leave them unless you choose to make them consistent.
   - Re-run `state-surface-contrast-guard-overlays-chrome.spec.ts` green at 2 workers. Then update `files-modified.md`,
     `design.md` D4 ("Where it applies") and `evidence-fix-green.txt` to name the two added sites.
   - Re-check exhaustively with
     `grep -rn 'toHaveAttribute("data-theme"' e2e/state-surface-contrast-guard*.spec.ts e2e/support/state-surface-contrast-guard*`.
     Every hit must be preceded by `gotoAndAwaitAppBoot`, not a bare `goto`. Paste that grep into the evidence.

### Non-blocking notes

- Nothing protects the call sites against a revert, and CR1 shows the concrete cost: a site was missed because only
  review holds call-site coverage. A cheap option is a small static check, for example a node script or a tiny jest
  test that fails when a guard file has `page.goto(` directly followed by a `data-theme` assertion. That is optional,
  and it could be a follow-up candidate rather than part of this PR.
- Follow-up candidate, as the evaluator noted and D4 states: `newCell`'s dashboard-button assertion still spends one
  default 5 s window on the `auth/me` response plus `GET /api/dashboards`.
- Housekeeping: I started the lane servers with start-servers.sh and stopped them with stop-servers.sh
  (`STOPPED ports=7543,10450`). `ss -ltn` confirms both ports are free. I created no scratch worktree and added no load.
