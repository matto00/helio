## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `2a5aac0824716497c7ebfbfd818c3699f440070e`, live base `a4e28f65fb935af1b921934415b521ee1e24739d`
(origin/main via `resolve-review-base.sh`). The executor's cycle-1 commits are e93d5e867 and 2a5aac082, on top of the
merged redesign (ab97d9fc6). Running-app evidence is in `ui-verification.md` and `ui-verification/` (task 4.6).

### Gates (my own fresh runs)

| Gate | Result |
| --- | --- |
| `npm run lint` | pass |
| `npm run format:check` | pass |
| `npm --prefix frontend run typecheck` | pass |
| `npm --prefix frontend run build` (run after the last commit) | pass |
| `npm test` (`HELIO_JEST_MAX_WORKERS=2`) | pass: root 128 suites / 1309 tests; frontend 1126 suites / 11611 tests |
| `cd backend && sbt testFull` (`HELIO_TEST_JVM_XMX=2g`) | pass: 12496 succeeded, 0 failed (includes `SoftenAppearancePresetsMigrationSpec`, `UserPreferencesCanvasRoutesSpec`) |
| `node scripts/check-schema-drift.mjs` | pass |
| `openspec validate audit-minor-redesign --type change` | valid |
| e2e (targeted, 179 tests, throwaway DB, 1 worker) | **6 failed**: see Phase 3 |

The backend and the e2e ran only against a throwaway PostgreSQL cluster (`DATABASE_URL` exported in the same command as
every run). V156 was applied only there and to the embedded test databases.

### Phase 1: Spec Review — FAIL

- **Task 3.3 is not met.** tasks.md leaves it unticked. The task covers the grain AND tonal holes, verified by
  screenshot in light and dark, and starts from a grep list of every opaque `--app-bg`/`--panel-surface` painter. Only
  grain was patched (`--canvas-grain` on 6 surfaces). No list was recorded and no tonal screenshot was taken. Measured
  on the running app (light, tonal, Settings audit table): the sticky header paints `rgb(244,242,237)` beside canvas
  `rgb(248,246,242)`. That is a flat band of 4-5 levels on a selectable option
  (`ui-verification/settings-audit-tonal-1280-light-HOLE.png`). In dark the gap is about 1.5% (barely visible).
- **The home-page spec delta grants itself an exception to HEL-1665.** `specs/home-page/spec.md:4`, Requirement "Key
  numbers strip", says key numbers "MAY move the shelf and timeline down by the strip's own height ... a deliberate
  exception to the zero-movement rule for accounts with metric Outputs only". No owner ruling backs this; it is the
  executor's own wording. It also contradicts the same file's "Timeline does not move on load" scenario (line 130:
  "neither the run timeline card's top edge nor the top of its content moves (0px)"), which does not exclude metric
  Outputs. The requirement also opens with "Below the shelf, Home SHALL show ..." while the strip renders above the
  shelf (and the same paragraph later says "above the shelf").
- **Task 4.2 is marked done, but the e2e it names do not pass.** `hel1578-home-changed-dot` (4 tests) fails on a locator
  made stale by the "Recently changed" feed. `hel1578-home-page:61` fails reproducibly. AC6 ("browser specs whose text
  or behaviour changed are run and pass") is not met.
- C1 is honoured. `storyPrefs.ts` returns on only for `=== "on"`, with tests for unset/off/on. The flag-off parity tests
  are `tidyLayout.test.ts` ("with the story flag unset") and `DesktopPanelGrid.story.test.tsx` ("flag unset ... an
  edit-mode drag writes exactly what RGL reported"). The story code makes no network call. In the running app, flag
  unset gives 0 `.story-*` elements and flag `on` merges the two adjacent "Total spend" panels.
- Canvas seam (AC3): the fixtures, the server spec and the client contract test are present. Live check: an unknown
  value gets 400 "canvas must be one of: dots, grain, plain, tonal", `null` clears, and `/api/auth/me` carries
  `canvas`. The schema-drift check passes.

### Phase 2: Code Review — FAIL

1. **KeyNumbersStrip "fix" moves the regression; it does not remove it.** `frontend/src/features/home/ui/KeyNumbersStrip.tsx:17`
   now renders nothing while loading. For any account with a metric Output, the strip appears once shelf content
   arrives and pushes everything below it down. Measured with a per-animation-frame probe on a cold `/home` load
   (evidence persisted):
   - 1280x900 dark: shelf 193 -> 332px and run timeline card 393 -> 532px (+139px) at about 1.5 s
     (`.concertino/runs/HEL-2030/evidence/openspec/changes/audit-minor-redesign/ui-verification/keynums-shift-1280-dark.json`).
   - 375x812 light: +131px
     (`.../keynums-shift-375-light.json`).

   The executor's claim (a collapsing skeleton moved the timeline 200px at 605-612px) is consistent with the old code:
   the skeleton showed whenever `status` was not ready/idle, then collapsed to nothing for accounts without numbers.
   But the replacement only trades that account class for the other one.
2. **No test exercises the strip's load behaviour.** There is no render test of `KeyNumbersStrip`/`HomePage` with metric
   Outputs, and the HEL-1665/1749 load-stability e2e seed (`e2e/support/homeLoadProbe.ts` `seedHome`) creates `table`
   Outputs only. So every movement assertion passes whether or not the strip shifts the page. This is why the
   regression above is invisible to the gates.
3. **e2e expectation changes, judged one by one** ("fixture change is a symptom"):
   - `e2e/support/hel1735-feature-hover.ts` T1. Re-pointing to an inactive tab is justified: `DashboardTabBar.css`
     gives the active tab no hover wash. The `desktopOnly` flag drops every touch check of tab sticky-hover, though.
     The active tab could stay a touch instance, since tapping it does not change state. Non-blocking.
   - P3 re-recorded paint. Genuine: `PreferencesEditor.css:96` changed the hover from `--app-surface-soft` to
     `--app-surface-raised` (light `#ffffff`, dark `#232019`, matching the new values).
   - hel1665/hel1749 line counts. Genuine: the default sentence changed from "All quiet: nothing has changed, failed or
     been missed." to "All quiet: nothing failed or needs you.", which is one line from 375px. The Mono override in the
     hel1749 reduced-motion test keeps the two-line case it is about. `e2e/support/hel1665-home-phone-stability.ts:21`
     still says "where the default sentence is two lines"; the comment is now stale.
   - hel1665 `sideFirstCard.top` unpinned. This is a weakening. "Recently changed" moved the card, so the right fix
     was to pin the new boxes (`.home-recent` top, then the next card's top), not to drop the side column's top from
     the settled-layout check.
   - hel1578-home-page:104 `a.home-card` locator. Genuine: "Recently changed" rows are links whose names also contain
     the dashboard name (strict-mode ambiguity, confirmed live). The same fix was not applied to
     `hel1578-home-changed-dot.spec.ts`, which now fails.
4. Grain patch (`App.canvas.css`, `--canvas-grain` token): clean, DRY, applied to the right painters. On the running
   app the sticky audit header on grain carries the noise.
5. Audit "Sorted within this page" (`AuditEventTable.tsx`): correct condition (more pages and a non-default sort),
   with unit tests, and it shows on the running app. `sessionStorageAllowlist.ts`/`storyPrefs.ts` sign-out hook: the
   live check passed.
6. No file over the ~400-line budget among the changed files. No mechanical DESIGN.md token violations in the
   executor's CSS (the `--font-body` -> `--font-sans` fix is correct).

### Phase 3: UI Review — FAIL

Running-app check (task 4.6) is recorded in `ui-verification.md`. Every area in the brief was covered; see the table
there. Failures:

- Key numbers layout shift on load (above): +139px at 1280, +131px at 375.
- Tonal hole on the sticky audit header in light (above).
- e2e: `hel1578-home-changed-dot.spec.ts` :111, :144, :185, :200 fail with a strict-mode violation (`/^Dot A/` matches
  `a.home-card` and `a.home-recent__row`). `hel1578-home-page.spec.ts:61` fails at line 138 (`Retry|Running…` not
  visible after Retry) 3 of 3 times; not root-caused. `hel1574-shell-rail-rail-and-list.spec.ts:181` failed once under
  load and passed 2 of 2 on re-run (flake, not counted). All four hel1665 variants (light and dark), hel1735, hel1749,
  both hel1585 importers, hel1392, hel1780 and the three hel588 Inspect specs pass.

Passed on the running app:
- flat panels;
- hover/focus reveal (opacity 1 on keyboard focus);
- inactive-tab hover;
- Settings layout and paged audit table with the sort note;
- default canvas `plain`;
- grid guide hidden on dots;
- story flag absent/on;
- sign-out clears `helio.storyArrangement.*`;
- list pages: sr-only `h1`, no "View all", shell heading visible with the list collapsed.

Console: only the expected pre-login `401 /api/auth/me` and `404 .../schedule` (no schedule). There are also ECharts
"Can't get DOM width or height" warnings when a fullscreen chart opens (not checked against main).

### Overall: FAIL

### Change Requests

1. **Remove the key-numbers load shift** (`frontend/src/features/home/ui/KeyNumbersStrip.tsx`,
   `HomePage.tsx`). Neither a collapsing placeholder nor a late insertion may move the shelf or the timeline.
   - Options include placing the strip where its arrival moves nothing measured, or reserving its slot only when the
     account has a metric Output, using data available before the histories arrive.
   - If no zero-movement design is acceptable, raise it to the owner as a ruling (an exception to HEL-1665); do not
     write the exception into the spec unilaterally.
   - Either way, delete or reword the self-granted exception in `specs/home-page/spec.md:4`, and fix "Below the shelf"
     to match the rendered position.
2. **Add the missing test.** Seed at least one metric Output with history in a HEL-1665-style load probe (light and
   dark, 375 and 1280), and assert 0px movement of the shelf and timeline from first paint to settled. Show it red on
   the current HEAD before the fix.
3. **Finish task 3.3 for tonal.** Record the grep list of opaque `--app-bg`/`--panel-surface` painters over
   `.app-content` in the change folder. Fix the tonal holes, or get a recorded ruling that the measured 4-5 levels are
   acceptable. Add light and dark tonal screenshots of a sticky header scrolled near the top of the page, then tick 3.3.
4. **Update `e2e/hel1578-home-changed-dot.spec.ts`** for the "Recently changed" links. Scope the `card(...)` helper to
   `a.home-card`, as hel1578-home-page:104 does. Then re-check its request-budget assertions ("Home adds one request
   of its own", `calls.length < 25`, no `/api/pipelines/<id>/...` calls) against the new feed, and run all 5 tests
   green.
5. **Root-cause `hel1578-home-page.spec.ts:61` (line 138)** with a probe. First establish whether it also fails on
   origin/main in the same setup. Fix the defect, or the test if the redesign genuinely changed the Retry flow, and
   run it green. Do not loosen it without a cause.
6. **Restore a settled-layout pin for the side column** in `e2e/hel1665-home-phone-stability-light-dashboards-first.spec.ts`
   (pin `.home-recent`'s top and the next card's top at their new measured values) instead of dropping
   `sideFirstCard.top`. Fix the stale comment at `e2e/support/hel1665-home-phone-stability.ts:21`.

### Non-blocking Suggestions

- Keep a touch instance for the dashboard tab in hel1735 (the active tab: a tap does not change its state) so touch
  sticky-hover on tabs stays covered.
- Design judgment for the skeptic:
  - A single key number stretches the full content width (`home-keynums-1280-light-dots.png`).
  - Dots show through flat table rows (`dashboard-dots-1280-light.png`).
  - On list pages, "Add source" / "New pipeline" now sit below the table.
- ECharts "Can't get DOM width or height" warnings when the fullscreen overlay opens. Compare against main.
- `.playwright-mcp/` output from the review browser went to the main checkout, which already had that folder. Nothing
  was written to the repo root of this worktree.
