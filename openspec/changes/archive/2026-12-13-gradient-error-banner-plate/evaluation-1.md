## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `1c7373909e7c1e9ddc3352a0de1d9e5563ce01fb` (base `bb901d2a1`, resolved live from `origin/main`).
Commits: `bac45fd5e` (red), `1c7373909` (fix).

### Phase 1: Spec Review — PASS

- AC1 (4.5:1 on every gradient and texture background, both themes, 1280 and 390 px, measured against the running
  app): met. The new spec covers all 8 `DASHBOARD_GRADIENT_PRESETS` (parsed from `theme.ts`, not a hand list), an
  authored black-to-white gradient, grain and paper textures, two window colours and an image, in both themes at 1280
  and 390 px. My own run printed text/icon 4.82:1 light and 5.88:1 dark, and Retry 12.76:1 / 13.85:1, on every
  custom-canvas cell. The band is uniform (spread 1). The fix is opaque `--app-bg` under the wash, so the result
  holds for arbitrary user gradient stops by construction.
- AC2 (red first on the worst gradient): met. `bac45fd5e` adds the spec and `red-run.txt` and does not touch
  `App.dashboardCanvas.css`. `git diff bac45fd5e 1c7373909 -- e2e` is empty, so the spec was not changed to turn
  green. I also checked the red independently in the running app: with the old gradient rule restored by an injected
  style (`background: var(--app-error-surface)`), the light-theme black-to-white banner shows dark-red text on a
  grey-through wash. With the fix, it shows on the plate.
- AC3 (image keeps its HEL-2083 plate; default unchanged): met. `hel2083-image-tinted-rows.spec.ts` passes unchanged
  apart from the `TINT_ALLOWANCE` import. The new selector requires `[data-dashboard-canvas]`, which
  `useDashboardCanvasStyle.ts:49` omits for `default`. The spec's default cell asserts computed `background-image:
  none`, a computed `background-color` equal to the resolved `--app-error-surface`, and a band spread of at most 3.
  It passed.
- No AC was silently reinterpreted. The ticket's 2.12 / 3.22 figures differ from the re-measured ones (1.22 to 1.56
  light, 1.27 to 1.33 dark). `measurements.md` explains the difference.
- Tasks 1.1 to 3.4 are all ticked, and each matches the diff.
- Scope: one widened CSS selector, a DESIGN.md carve-out sentence, the spec, a support helper, and one import change
  in hel2083. Widening the rule to `color` and `image` is a documented design decision (D1). No scope creep.
- No API or schema change. The spec delta (`specs/dashboard-backgrounds/spec.md`) matches the implemented behaviour.
- CONSTRAINTS: `[]`, so nothing to honour.

### Phase 2: Code Review — PASS

Gates I ran myself in `WORKTREE_PATH` after `cd frontend && npm ci`:

- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `npm run typecheck`: exit 0
- `npm run check:e2e-types`: exit 0
- `npm test` (3 workers): root 133 suites / 1,373 tests and frontend 1,195 suites / 12,179 tests, all pass
- `npm --prefix frontend run build`: exit 0
- The diff has no `backend/**` change, so `sbt testFull` did not apply.

The two e2e specs ran against the lane DB `helio_hel2103`:

- Command: `playwright test e2e/hel2103-gradient-error-banner.spec.ts e2e/hel2083-image-tinted-rows.spec.ts
  --workers=2`
- Result: 28 passed (12 + 16) in 3.4 min.
- Per-user `/api` requests: at most 51 in a 60 s window, against a limit of 120. No 429s.

Checklist:

- CONTRIBUTING file-size rule:
  - `App.dashboardCanvas.css` grows from 276 to 278 lines.
  - The two new e2e files are 129 and 224 lines.
  - `hel2083-image-tinted-rows.spec.ts` is 177 lines.
  - No source file is created or grown past ~400 lines.
  - `DESIGN.md` (2,210 to 2,212 lines) is a prose standard, not a source file, so the source-file budget does not
    apply.
- DESIGN.md [mechanical]: no new tokens, raw values or new components. The plate reuses `--app-bg` and
  `--app-error-surface`, and the carve-out text names it.
- DRY: `TINT_ALLOWANCE` is extracted to one shared constant. The spec reuses the `hel2029-backgrounds.ts` helpers
  (`loginFor`, `seedBoard`, `contrast`, `MAX_DELTA`, `THEME_BASE`) and `uploadSolidImage`.
- Deviation from design D2: the gradient presets are regex-parsed from `theme.ts`, not imported. I verified the
  stated reason with a scratch probe (`tsc -p` extending `e2e/tsconfig.json` and importing `theme.ts`). It fails with
  `frontend/src/config/env.ts: Property 'env' does not exist on type 'ImportMeta'`, reached through the `dashboard.ts`
  to `panel.ts` type graph. The parser throws if it finds fewer than 8 presets or a preset with fewer than 2 stops.
  The deviation is justified and has a loud failure mode.
- Type safety: no `any`. The two non-null assertions (`boundingBox()!`, `getContext("2d")!`) are standard in this e2e
  suite.
- Tests are meaningful: the min/max-luminance band plus the uniformity assertion catches both the gradient regression
  and a restored texture tile. Per `measurements.md`, mutation 2 was caught by the uniformity assertion.
- Error handling and security: not applicable (CSS and a test).
- Dead code: no unused imports and no TODO/FIXME. ESLint with zero warnings passes.
- Over-engineering: none. One rule replaces the per-kind rules.

### Phase 3: UI Review — PASS

Servers were started with `start-servers.sh` (lane DB) and `assert-phase.sh servers` printed PASS. In the shared MCP
browser I confirmed port 7535 and no open dialog, then registered a throwaway user. I seeded black-to-white gradient,
Dusk gradient, grain texture and default dashboards. The panel-list GET was forced to fail by rewriting the XHR URL
in the page, and I switched dashboards client-side.

- Happy path, gradient, dark 1280:
  - The `role="alert"` banner reads "Failed to load panels." with a Retry button.
  - Computed `background-color` is `rgb(15, 14, 13)` (opaque `--app-bg`), with the wash `linear-gradient` above it.
  - Text is `rgb(241, 123, 103)`.
- Gradient, light 1280:
  - Background is `rgb(244, 242, 237)` plus a 10% wash.
  - Text is `rgb(175, 51, 37)`, which I computed at 4.86:1 against the composite.
- Texture (grain), light 390:
  - The banner is on the plate with no tile in its background stack.
  - It is 366 px wide at a 12 px inset, with no horizontal page overflow.
- Keyboard: Retry is a native `<button>` with the accessible name "Retry", and it takes focus.
- Console: the only errors are the 404s I caused on purpose. No unhandled exceptions.
- The default background was verified by the spec's default cell, not in the browser: that dashboard's panels were
  already cached in the browser session.

Corroborating screenshots are in `/home/matt/Development/helio/.concertino/scratch/HEL-2103/`:
`eval-worst-dark-after.png`, `eval-worst-light-after.png` and `eval-worst-light-old-emulated.png`. They are not
load-bearing: the verdict rests on the computed-style values above and my own e2e run, so I did not persist them.

Cleanup:

- I deleted my throwaway user by exact id through `deleteUsersAndFolders`.
- I stopped the servers with `stop-servers.sh` and confirmed both ports are free.
- The MCP browser is back on `about:blank` with the theme key cleared.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `e2e/hel2083-image-tinted-rows.spec.ts:18` now imports `TINT_ALLOWANCE` from `./support/hel2103-banner`. Loading
  that module reads and regex-parses `theme.ts`, so a change to the preset declaration's shape would also break the
  unrelated HEL-2083 spec at import. Consider moving `TINT_ALLOWANCE` into `e2e/support/hel2029-backgrounds.ts`,
  which both specs already import.
- `DESIGN.md:78`: the last line of the edited carve-out runs past the paragraph's ~80-column wrap. This is cosmetic;
  Prettier accepts it.
- Process note, not a code defect: the executor admitted using pipes and redirects on some test runs, against the lane
  rules.
- Follow-up candidates (from `measurements.md`; not filed):
  - The grid-colour-only dashboard banner measures 2.37 light / 2.26 dark (re-measured in my run: 2.26 dark).
  - On the worst gradient: the phone refresh line, the phone chip row (dark), and the empty state and cross-filter
    indicator Clear (light).
