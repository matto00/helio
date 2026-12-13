## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `a16a615ae82430202c54569335e86cbbb60abf88` against the base resolved live by `resolve-review-base.sh`
(`dac1cf6760a16f95ead73d914a59fab989437c9c`, exit 0). Evidence root: `/home/matt/Development/helio/.concertino/runs/HEL-2099/evidence/.concertino/scratch/HEL-2099/skeptic/` (`EV/` below).

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY`.
- **AC1, the guard reads the backdrop with hovered ancestors.**
  - In `e2e/support/state-surface-contrast-guard/probe.ts:94`, `readBackdrop` runs inside the forced-state loop. It runs
    after `settleTransitions` and the state snapshot, and before `page.mouse.move(0, 0)`.
  - The pre-loop read is gone, so no code path can use the resting backdrop.
  - The hover is a real-pointer `locator.hover`, so every ancestor is in `:hover` when the backdrop is read.
- **AC2, red first, reproduced independently.**
  - I created a detached scratch worktree at the red commit `a464923af`. At that commit
    `git diff dac1cf676 a464923af -- e2e frontend` shows only the new spec, so the guard there is unmodified.
  - I ran the fixture spec in that worktree against the main checkout's Playwright. It failed exactly as claimed:
    `probe.ts`'s wash cell reported `Expected: "fail" / Received: "pass"` at spec line 52, and lines 50-51 (both cells
    probed) passed. The scratch worktree has been removed.
  - The pre-fix placement of the read is the same as the mutation, so this run is also the mutation evidence.
  - On HEAD the fixture passes; it is included in the full run below.
- **AC3, the whole guard set passes on HEAD.** I ran it on fresh lane servers (`start-servers.sh` and
  `assert-phase servers` PASS, lane DB `helio_hel2099`):
  - Command: `e2e/state-surface-contrast-guard*` plus `hel1582-...-state-contrast.spec.ts`, 2 workers,
    `HEL_GUARD_LOG_RATIOS=1`.
  - Result: **43 passed (4.2m), exit 0.**
  - Every cell reports `unresolvedFraction=0.000` (40 cells).
  - The fixed surfaces measure 1.1221 in dark and 1.1790 in light:
    - "Test connection" at 1440 and 1100
    - "Share" on `/pipelines`
    - the connector row actions trigger
  - The only `fail` lines in the log are the pre-existing exempt `bottom-nav__tab` entries (`ratio=n/a`).
    `finish.ts` and its exemptions are untouched by this diff.
- **The CR1 fix from round 1 (compact spine row menu trigger)** is in `PipelineSpine.rowMenu.css:227-234`.
  - The rule sits inside the `@container spine-column (max-width: 226px)` block and is gated by `(hover: hover)`.
  - It applies to unselected rows only, and its specificity beats the wide rule at lines 71-75.
  - I confirmed it in the running app at 1000x800 (row width 207 px), with a real pointer on the row and then on the
    trigger:
    - **Dark:** `:hover` true on both. The trigger is rgb(22,21,20) on the menu backing rgb(35,32,25); before the fix
      both were rgb(35,32,25).
    - **Light:** the trigger is rgb(239,236,230) on rgb(255,255,255).
    - Screenshots: `EV/r2-spine-row-trigger-hover-dark-zoom.png`, `EV/r2-spine-row-trigger-hover-light-zoom.png`,
      `EV/r2-spine-trigger-hover-dark-1000.png`.
  - Visual judgment: a clear, quiet square on the row tone in both themes. It is the same rung the base
    `.popover__trigger:hover` uses everywhere else.
- **The other fixed hovers, re-checked fresh.** Connectors "Test connection" at 1440 in dark: `:hover` true on the
  button and the row, with the button rgb(22,21,20) on the row rgb(35,32,25) (`EV/r2-conn-test-hover-dark.png`).
  Light and the other widths are covered by the guard ratios above.
- **No other live instance of "hover equals hovered ancestor".**
  - I wrote a CSSOM scan (`EV/scan2.js`). For every rendered element with a `:hover` background rule, it resolves the
    backdrop through ancestors' hover rules (`X:hover` and `X:hover .child`), choosing the winning rule by specificity
    and then source order. It flags opaque pairs below 1.10.
  - I validated the scan both ways:
    - Re-injecting the pre-fix Share rule flagged Share at r=1.
    - Re-injecting raised on the compact spine trigger flagged it at r=1 in both themes. So `@container` rules are
      handled.
  - I then swept these routes at 1440, 1000 and 768, in both themes, with a seeded dashboard and text panel, source,
    pipeline (2 steps), connector and settings:
    - `/home`, `/dashboards`, `/dashboards/:id`, `/sources`, `/sources/:id`, `/pipelines`, `/pipelines/:id`,
      `/connectors`, `/settings`
    - plus `/chat` at 1440
  - Result: **zero findings everywhere.**
  - Limit: open menus, modals and Output panels were not rendered in this sweep. The guard's overlays spec covers
    overlays.
- **File length:** probe.ts 173, the fixture spec 54, ConnectorsPage.css 338, PipelinesPage.css 183,
  PipelineSpine.rowMenu.css 291. All are under 400.
- **Console:** the only errors are the expected `404` on `/api/pipelines/:id/schedule` for an unscheduled pipeline.
- **Cleanup:**
  - I deleted my throwaway user `792c2723-…` by exact id via `buildUserDeleteSql`; a count afterwards returned 0.
  - I stopped the servers with `stop-servers.sh` (`STOPPED ports=7531,10438`).
  - I ran `npm ci` at the worktree root because the root `node_modules` was missing; it is gitignored.

### Verdict: CONFIRM

All three ACs trace to code and to reproduced runtime evidence. The round-1 change request is fixed and visible in both
themes, and an independent, mutation-validated scan finds no remaining instance of the pattern on the shipped pages.

### Non-blocking notes

- **Guard coverage gap, carried over from round 1:** no guard cell renders the compact spine (container 226 px or
  narrower, for example a 1000 px viewport). That is why the spine trigger needed a manual catch. It is worth
  orchestrator triage as a follow-up narrow cell.
- `DESIGN.md` A.2 does not name the spine-menu surface. That is optional: the general "control inside a hovered raised
  row" row covers it.
- `first-run-templates__chip` (round-1 note): a hover that matches its resting backdrop, with no hovered ancestor
  involved. It is not this ticket's pattern and has not been confirmed with a pointer.
