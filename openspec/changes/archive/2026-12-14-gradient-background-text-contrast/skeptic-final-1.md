## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `78bde2c2cb84e18c152e7f9bce5bfc2033647175`. The base was resolved live with `resolve-review-base.sh` to
`f19c0e8d6` (origin/main), and the diff is `f19c0e8d6...HEAD`.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY` (ambient driver scratch dir, branch matches).
- **Diff, read in full.** The product change is in `frontend/src/app/App.dashboardCanvas.css`:
  - The four image-only plate rules (empty state, refresh line, chip row, cross-filter) are widened to
    `[data-dashboard-canvas]`, and `--canvas-fill-layer` is dropped from them.
  - A `.panel-list[style*="--dashboard-grid-background-override"]` branch is added to each rule and to the HEL-2103
    banner rule.
  - The refresh-line padding override comes after the plate body and lists both selectors.
  - The other changes are the DESIGN.md §2 carve-out wording and one `App.canvas.test.ts` exclusion entry. No new
    colours and no new tokens. The approach is the same as HEL-2103's: an opaque `--app-bg` plate with any wash laid
    over it.
- **AC1 (4.5:1 on the strongest presets, both themes, before and after).**
  - Before: `red-run-current-code.txt` was committed in `e9014e135`, which touches no `frontend/**` file. It records
    8 + 4 failures, and `measurements.md` §1.3 has the full current-code matrix (for example slate light 1.64, meadow
    dark 1.41, grid-only banner 2.37 / 2.26).
  - After: I re-ran all four `hel2120-text-contrast-*` spec files myself against servers I started (dev 7552, backend
    10459, lane DB `helio_hel2120`, `--workers=2`): **12 passed (1.7 m), 0 x 429**.
  - Every custom cell (black-to-white, slate, ember glow, meadow, dawn, grain, `#ff2d6f`, grid-only, colour + grid)
    painted the default's own pixel with spread 0-1. Lowest figures:

    | surface | light | dark |
    | --- | --- | --- |
    | empty description | 5.73 | 7.81 |
    | refresh line | 5.73 | 7.81 |
    | inactive chip | 14.96 | 16.80 |
    | cross-filter Clear | 5.31 | 6.92 |
    | grid-only banner | 4.82 | 5.88 |

  - The `default` figures are unchanged (14.96 / 5.73, 16.80 / 7.81).
- **AC2 (DESIGN.md, matching HEL-2103).**
  - It uses tokens only (`--app-bg`, `--app-accent-dim`, `--app-error-surface`, `--app-radius-sm`, `--space-3`).
  - DESIGN.md §2 is updated in the same change.
  - It reuses the existing image-canvas plate rather than adding a new treatment.
- **AC3 (e2e check proved red).**
  - The red run on unmodified CSS is a genuine red: it was committed before the fix, with no frontend change in that
    commit.
  - The four mutations are recorded in measurements.md. I did not re-run them. The red-first run, plus my green run
    showing spread 0 on cells that measured 1.3-3.5 before, is enough to show the specs exercise the fixed path.
- **AC4**: `TINT_ALLOWANCE` is now exported from `e2e/support/hel2029-backgrounds.ts` and removed from
  `hel2103-banner.ts`. The two consumers import it from there (diff).
- **Gates I ran fresh**: `App.canvas` jest 6/6, `npm run lint` clean, `format:check` clean, `check:e2e-types` clean.
- **Visual judgment in the running app (1280 px).** I used a throwaway user of my own, since deleted by exact id with
  `buildUserDeleteSql` (0 rows remain).
  - **Dawn pastel, dark** (`/home/matt/Development/helio/.concertino/runs/HEL-2120/evidence/.concertino/scratch/HEL-2120/skeptic-dawn-empty-A.png`):
    the empty state sits on a near-black plate at the control radius over the scrim-dimmed pastel. It reads as a
    surface, like the image look.
  - **Dawn pastel, light** (`/home/matt/Development/helio/.concertino/runs/HEL-2120/evidence/.concertino/scratch/HEL-2120/skeptic-dawn-empty-light.png`):
    the plate is a soft cream card on the pastel. It is not over-plated or heavy; the contrast step is gentle and
    cohesive with the panel cards.
  - **Grid-colour-only `#ff2d6f`, light** (`/home/matt/Development/helio/.concertino/runs/HEL-2120/evidence/.concertino/scratch/HEL-2120/skeptic-gridonly-empty-light.png`):
    a clean plate on the saturated grid.
  - **The evaluator's persisted phone (meadow dark) and cross-filter (slate light) screenshots**: the refresh line has a
    slim plate, the chip row a full-bleed plate under the nav, and the cross-filter row an accent wash on an opaque base.
    All three are consistent with the image-canvas look.
  - I accept the hero's 12 px plate padding (in place of 64 / 32). Its 320 px minimum height keeps the proportions.
- **Over-matching probe** (the shell attribute covers the sidebar).
  - The Share dialog's `.ui-empty-state` is portaled outside the host: computed background transparent, padding
    64 px 32 px, so it is unaffected.
  - The sidebar filter does not render an empty state while the active dashboard is pinned.
  - Only the panel list's `.ui-empty-state--main` matched (computed `rgb(15,14,13)`, 12 px).
- **Console**: one 401 on `/api/auth/me` before login, none after.
- **Lane hygiene**: I stopped the servers with `stop-servers.sh` (`STOPPED ports=7552,10459`) and left the browser on
  `about:blank`.

### Verdict: CONFIRM

### Non-blocking notes

- `App.canvas.test.ts` excludes the whole of `app/App.dashboardCanvas.css` from the opaque-painter guard, not just the
  plate rule. That matches the guard's existing whole-file granularity. A future unlayered `--app-bg` painter added to
  this file would pass silently, though. A selector-level exclusion would be tighter if the guard ever grows one.
- The grid-colour-only share view (`.public-dashboard-viewer--grid`) is not covered, by design (non-goal). The
  executor already lists sidebar empty states under a custom canvas as a follow-up candidate. I found none reachable
  in the dashboards view.
- No owner ruling is needed.
