## Skeptic Report: final gate (round 1, skeptic-final-1.md)

- Reviewed HEAD: `7d23cfe9bcbfaf6c89e34cd1cf2a3eb0c3b554c2`.
- Base: resolved live with `resolve-review-base.sh`, which gave `a4e28f65fb935af1b921934415b521ee1e24739d`, the merge base with origin/main.
- origin/main was fetched fresh and is now at `cd4593100`.
- The diff is 221 files, +10742/-1164.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=<worktree> branch=task/minor-redesign-audit/HEL-2030`.

**Environment.**
- I ran my own throwaway Postgres cluster on port 55463, in a fresh scratch dir. The backend migrated it to `max(version)=156`.
- I started my own servers on ports 7462 and 10369 with `start-servers.sh`, exporting `DATABASE_URL` in the same command. `assert-phase.sh servers` printed `PASS servers`.
- I stopped the servers with `stop-servers.sh` (`STOPPED ports=7462,10369`), then stopped the cluster and deleted it.
- The shared dev DB was never touched, and I did not read any `.env` file.

**Fresh gates.**
- Full frontend Jest suite (`HELIO_JEST_MAX_WORKERS=2`, nice 19): **1127 suites / 11617 tests passed, exit 0.**
- Backend specs, `sbt testOnly *UserPreferencesCanvasRoutesSpec *SoftenAppearancePresetsMigrationSpec *UserPreferencesRoutesSpec`: all three spec classes ran. Result: `Tests: succeeded 32, failed 0`, exit 0.
- `openspec validate audit-minor-redesign --strict`: valid.
- `e2e/hel2030-home-key-numbers-load.spec.ts` (2 workers, throwaway DB): **8 passed.**
  - The measurements match `keynumbers-load-evidence.md` exactly: 375px moves 455.8 to 590.8 (strip 111 + gap 24 = 135); 1280px moves 393 to 536 (111 + 32 = 143).
- I reproduced the evaluator's numbers independently. This matches the owner ruling (a): the strip moves the page by its footprint once, and accounts without key numbers move 0px.
- Cycle 3 (`4e40e100c..HEAD`) changed only comments and text in code files; I confirmed this by grepping the diff for non-comment +/- lines. So the cycle-2 e2e log (`ui-verification/c2-e2e-run.log`, pasted output: `197 passed (20.9m)`) still stands, and I did not re-run the whole e2e set.

**1. Acceptance criteria and spec faithfulness**
- **Gate chain.** The evaluator ran three cycles and the skeptic design gate ran twice. Every finding is fixed, or ruled on by the owner (rulings (a) and (b) are in ticket.md, first-hand).
- **Running-app check.** The evaluator recorded it in ui-verification.md for cycles 1 and 2. I re-checked it myself: dashboard view mode on dots in dark and light, edit mode on plain in dark, Settings, Sources list, fullscreen, and Home at 1280 and 390. Screenshots are listed below.
- **Canvas seam.** `UserPreferencesCanvasRoutesSpec` checks that the real routes write exactly what `shared-test-fixtures/user-preferences/*.json` contains, and validates against both schemas. The frontend contract test feeds the same files, and it passed in the full Jest run.
  - Schema deltas: `canvas` enum on the response, `canvas` enum plus `null` on the request.
- **Story decision.** The owner ruled `ship-behind-flag`. It has to be quoted on the PR (task 4.7, which is a delivery step).
- **Jest and backend.** Green, as above. CI on the PR cannot be verified before a PR exists; that is the orchestrator's next phase.
- **Changed e2e specs.** Run and passing: cycle-2 log (197) plus my fresh hel2030 run.
- **Spec deltas against code.** I traced each delta to code:
  - `canvas-style-preference`: route `enumField` plus the null branch, repository `CanvasStyles`, pre-paint script `app.html:22`, `DEFAULT_CANVAS="plain"`. The background-override rule (`App.canvas.css:86-95`) removes the texture.
  - `audit-events-ui`: `AuditHistorySection.tsx:74` (`morePages={total > items.length}`), with the note tested in `AuditEventTable.test.tsx`.
  - `panel-header-controls-reveal`, `home-page` (key numbers wording now matches the 135/143 measurements), `frontend-dashboard-polish`.
  - Every stale row in reconciliation-research.md §1 has a delta. The REMOVED requirement names exist verbatim in the main specs (`frontend-dashboard-polish/spec.md:47`, `audit-events-ui/spec.md:19`).
  - The home-page skeleton-lines requirement (old "431-604px two lines") is MODIFIED to the Mono-at-500px case. The phone-layout requirement's "one more than the default" became "two more than the one-line default".

**2. Security and privacy**
- **Canvas route.** Live against my backend: `PATCH {"canvas":"stripes"}` returned `400 {"message":"canvas must be one of: dots, grain, plain, tonal"}`, and `{"canvas":"dots"}` returned 200. The spec also covers numeric, wrong-case and mixed-valid-invalid bodies (400, nothing written), and that `null` clears idempotently without dropping other keys.
  - The unknown-field count message leaks no names.
  - `users` has no RLS; the merge is keyed on the session user (unchanged pattern).
- **Story arrangement keys.**
  - `storyPrefs.ts:86` registers `storyArrangements` with the session reset.
  - `sessionStorageAllowlist.ts:107` lists the `helio.storyArrangement.` prefix with `clearedBy: "storyArrangements"`, and `sessionResetGuard.test.ts:175` fails when a `clearedBy` hook is not registered.
  - `storyPrefs.test.ts:45` checks that only those keys are cleared.
  - The module is imported eagerly (`tidyLayout.ts`, `IconThumbnail.tsx`), which is the same pattern as `keptDrafts`.
- **C1 (no group data to the server).**
  - `ui/grid/story/*` makes no network calls; I grepped it for axios, fetch, dispatch and service.
  - With the flag on in view mode, RGL's echo of the derived fractional layout goes to `ignoreLayoutChange` (`DesktopPanelGrid.tsx` diff). In edit mode, `expandLayout` maps composites back to the members' integer items before `handleLayoutChange`. `handleDragStop` only pushes the pre-interaction snapshot.
  - Tidy: `isStoryPanelsEnabled() ? compactWithStories : compactLayout`. The flag-off equivalence is tested (`tidyLayout.test.ts:143`, plus `storyPrefs.test.ts` for unset, off and on).

**3. V156**
- **Non-superuser run.** `SoftenAppearancePresetsMigrationSpec` migrates as a `NOSUPERUSER NOBYPASSRLS` table-owning role, which is the shape of the RLS incident. Before running, it asserts that `relforcerowsecurity = true` and that the role flags are false. It checks that all 12 exact pairs are rewritten (upper-case hex, extra key kept) and that 9 near-miss shapes are untouched. It also checks that `last_updated` is unchanged and that FORCE is restored. It ran green just now.
- **Bracket and triggers.** Postgres DDL is transactional, so a failed UPDATE rolls the `NO FORCE` back too. The only dashboards row trigger (V127) acts only when `layout` or `layout_version` changes, so it is not touched.
- **Idempotent.** No new pair equals any old pair (checked by hand, and the spec's `already-new` case stays untouched). A re-run, or a dashboard already on a new hex, is a no-op.
- **Version.** origin/main (`cd4593100`, fetched now) ends at `V155__sql_sources_tls_mode_grandfather.sql`; its only new commit is a CI cache change. V156 is still free. Task 4.8 still requires re-checking just before the push.

**4. Were tests weakened?**
- **hel1735 T1 `desktopOnly`.** Not a weakening. The tab hover rule is inside `@media (hover: hover)` (`DashboardTabBar.css` diff), so touch devices have no tab hover to stick. A tap on an inactive tab activates it, so its post-tap paint reflects state, not hover. The new P3 and T1 hover pins were re-recorded for the flat-redesign paint, and the comment says so.
- **hel1665 and hel1749.** The line counts and thresholds follow the shorter sentence ("All quiet: nothing failed or needs you." is one line from 375px).
  - The hel1749 reduced-motion two-bar case moved to Mono at 500px so that a two-line case is still exercised. It now asserts `frags == lineCount` and `>= 2`, which is a real assertion and not a vacuous one.
  - hel1665 desktop PINNED keeps every base number. It replaces only `sideFirstCard` with `recent` (self-measured, since the feed is new) and `sideNextCard` (top shifted by the feed, height 89 = the base number).
- **hel1578 Retry.** The old line `Retry|Running…` toBeVisible could pass on either transient state. The new test asserts the outcome: "Resolved by a later run", no Retry left, the summary re-fetched, exactly one run POST. That is stricter. hel1578-changed-dot also gained an allow-list of new Home reads.
- **hel2030 load spec can go red.** It requires exactly 2 distinct values per series and a step of `height + gap` within 1px, or exactly 1 value and no `.home-keynums` for a no-metric account. Any extra shift, second move, placeholder, or a strip that renders for a no-metric account fails it.
  - The evidence file records red runs against two deliberate breaks, with the failing numbers.
  - I did not re-run the mutations, because the skeptic never modifies code. The assertions are falsifiable by construction.

**5. Visual cohesion** (I looked at every screenshot; all paths are in the evidence directory).
- **View-mode panels on dots, dark and light** (`skf1-ops-1280-dark-dots.png`, `skf1-ops-1280-light-dots.png`). The panels are flat, title hierarchy holds, and both themes match.
- **Dots through flat table rows.** The rows are transparent (`tbody tr` is `rgba(0,0,0,0)`), so on the opt-in Dots canvas the faint 1px field shows between rows. The data-grid header and filter band are a distinct raised band (`rgb(22,21,20)` against the body `rgb(15,14,13)` in dark), not a hole. Legibility is unaffected at this dot density, and the default is Plain. **Non-blocking.**
- **"Add source"/"New pipeline" below the list tables** (`skf1-sources-1280-light-dots.png`). The button was already below the table on main: `git show a4e28f65f:frontend/src/features/sources/ui/SourcesPage.tsx`, line 235, comes after the list, and the old `PageHeader` carried only a title. Removing the title only moves the table up. **Not a regression.**
- **Dots phase offset on sticky headers.** A 1px dot field restarting at the cell corner, on an opt-in canvas. It is disclosed in `opaque-painters.md` and the `App.canvas.css` comment. **Non-blocking.**
- **ECharts "Can't get DOM width or height" on fullscreen.** I reproduced it once when opening fullscreen (`skf1-fullscreen-1280-light-dots.png`), and the chart renders fully.
  - This change did not touch the fullscreen code path; its only diff is one CSS custom property, in `PanelFullscreenOverlay.css`.
  - The same warning class is recorded as pre-existing in two archived skeptic reports: `2026-10-09-panel-remount-row-refetch/skeptic-final-1.md:73` and `2026-11-17-draft-outputs-and-shapes/skeptic-final-1.md:54`.
  - I did not bisect it against a running main. **Non-blocking.**
- **Edit mode on Plain, dark** (`skf1-finance-edit-1280-dark-plain.png`). Cards paint the surface with a hairline and rounded corners. The grid-guide dots sit at gutter crossings, and the header controls are always shown.
- **Settings** (`skf1-settings-1280-light-dots.png`). The Canvas row sits between Motion and Theme with "The background behind every page.", matching the delta.
- **Home** at 1280 (`skf1-home-1280-light-plain.png`; despite the filename it was captured in dark, because the device theme was dark) and at 390 dark (`skf1-home-390-dark-plain.png`). Icon previews, the feed and the shelf are coherent.
- I did not run main side by side. Main/branch comparisons rest on source (`git show a4e28f65f:...`) and the archived reports cited above.

**6. DESIGN.md "Surfaces are opaque" carve-out.** It is coherent:
- It is scoped to view-mode dashboard panel cards.
- It keeps edit mode, popovers, modals and menus opaque.
- It names the only fill such a card paints (the user's panel colour).
- It tells inner sticky painters to use `--panel-surface`.
- §0.5, the token table, the shadow and canvas bullets, and the bordered-controls paragraph are all updated to match. It is written as a principle change, not a silent exception.

### Verdict: CONFIRM

### Standing constraint C1: CONFIRM (keep as written)

C1 still describes the shipped code exactly:
- The flag is on only for explicit `"on"`.
- No group entity, membership or role leaves the browser.
- With the flag on, edit-mode moves and Tidy save only ordinary integer member positions.
- With the flag off, Tidy and edit save match main (tested).

Keep C1 until HEL-2028 replaces the flag with persisted groups, then retire it.

### Non-blocking notes
- **Open delivery tasks:**
  - 4.7, the PR body: quote `ship-behind-flag`, the canvas-default ruling, the Surfaces-are-opaque principle change and the tonal known gap.
  - 4.8: re-check V156 is still free on origin/main right before the push.
  - 4.9: follow-ups, plus the tonal follow-up per ruling (b).
  - CI must pass on the PR; that is the last unverified acceptance criterion.
- **DESIGN.md canvas paragraph.** It says opaque sticky fills lay `--canvas-grain`. The real mechanism is `--canvas-fill-layer`, which carries dots or grain (`App.canvas.css:73-82`), and the Overlay/texture token row says the same. Reword it to `--canvas-fill-layer` the next time the file is touched.
- **`openspec/specs/appearance-preferences/spec.md` Purpose** still says "a type style, a density and a motion level". No delta touches the Purpose; add "and a canvas style" when archiving.
- **Home-page "Recently changed" requirement.** It says the feed "SHALL fill the room Needs attention and Up next leave when both are empty". The running app shows the feed above both, and both still render their empty states, so "fill the room" reads loosely. Consider rewording to the shipped behaviour (the feed is first in the side column).
- **Dots swatch** in Settings: at tile size the 26px dot field is barely visible, so the swatch reads almost like Plain. Polish only.
