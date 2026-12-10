# UI verification: HEL-2030 (task 4.6), evaluator cycle 1

Running app: this worktree's own servers (frontend 7462, backend 10369, started with `start-servers.sh`), backend
against a throwaway PostgreSQL cluster (port 55462, `DATABASE_URL` exported in the same command; Flyway reached V156
there, never on the shared dev DB). Reviewed commit `2a5aac0824716497c7ebfbfd818c3699f440070e`. Data: one fresh user,
the founder/finance/ops persona templates, plus one metric Output ("Total spend") with a panel, and a second panel
titled "Total spend" (adjacent, to exercise story merging). Screenshots are in `ui-verification/`.

## Results by area

| Area | Light | Dark | Result |
| --- | --- | --- | --- |
| Flat panels (view mode: no card fill/border/shadow) | `dashboard-ops-1280-light-plain.png`, `dashboard-dots-1280-light.png` | `dashboard-1280-dark-plain.png` | OK |
| Hover/focus-revealed panel controls | (same rules) | `panel-hover-controls-1280-dark.png` | OK. Opacity 0 at rest, 1 on hover; keyboard focus on "Refresh ..." gives opacity 1 after the transition (measured), controls stay in tab order |
| Dashboard tab hover (inactive tab washes whole, active none) | | `tab-hover-inactive-1280-dark-grain.png` | OK |
| Settings layout, colour fields | `settings-1280-light-grain.png` | `settings-1280-dark-plain.png` | OK |
| Audit table: paged, scrolling, "Sorted within this page" | `settings-audit-tonal-1280-light-HOLE.png` | `settings-audit-sorted-1280-dark.png`, `settings-audit-grain-1280-dark.png` | OK: 62 events, "1-50 of 62", "Page 1 of 2"; note appears when a sort is active |
| Canvas: plain | `dashboard-ops-1280-light-plain.png` | `dashboard-1280-dark-plain.png`, `home-1280-dark-plain.png` | OK; default `plain` for a user with no `canvas` preference |
| Canvas: dots | `dashboard-dots-1280-light.png`, `home-keynums-1280-light-dots.png` | (not captured) | OK; dots show through flat panel bodies (design judgment for the skeptic) |
| Canvas: tonal | `settings-audit-tonal-1280-light-HOLE.png`, `pipeline-tonal-1280-light.png` | `home-keynums-1280-dark-tonal.png` | **Hole remains**: the sticky audit header paints flat `--app-bg` over the gradient. Measured in light: header `rgb(244,242,237)` vs canvas beside it `rgb(248,246,242)` (4-5 levels). Task 3.3 left tonal unpatched |
| Canvas: grain | `settings-1280-light-grain.png` | `settings-audit-grain-1280-dark.png`, `dashboard-edit-grain-1280-dark.png` | OK; sticky audit header carries `--canvas-grain` (computed `background-image` is the noise URL) |
| Edit-mode grid guide | | `dashboard-edit-grain-1280-dark.png` | OK; `::before` content `""` on grain, `none` on dots (hidden) |
| Home glance: key numbers | `home-keynums-1280-light-dots.png` | `home-keynums-1280-dark-tonal.png`, `home-390-dark-grain.png` | **Layout shift**: see below |
| Home glance: recently changed, icon previews | `home-keynums-1280-light-dots.png` | `home-1280-dark-plain.png` | OK (single chart glyph for every Output panel is the known follow-up) |
| Inspect footer | e2e `hel588-cross-filter-panels-{fullscreen-inspect,table-narrowing-and-indicator,truncation-disclosure}` | | OK: all pass ("Filter by {dim} = {value}" / "Clear") |
| Story groups, flag unset | | `story-flag-unset-1280-dark.png` | OK: 0 `.story-*` elements, 5 separate cards incl. both "Total spend" panels |
| Story groups, `helio.storyPanels="on"` | | `story-flag-on-1280-dark.png` | Merged "Total spend" story, "STORY · 2 PANELS" |
| Sign-out clears `helio.storyArrangement.*` | | | OK: key present before sign-out, absent after; `helio.storyPanels` kept (as designed) |
| List pages: no in-page title; shell heading; "View all" only on detail | | `sources-1280-dark-grain.png`, `pipelines-list-collapsed-1280-dark-grain.png` | OK; sr-only `h1` present on /sources, /pipelines, /connectors; 0 "View all" links on list routes; shell heading visible with the side list collapsed |
| Pipeline step menu at 390px | | `pipeline-390-dark-grain.png` | Phone uses chevron rows (no row menu at this width) |

## Key numbers strip moves the page on load (load-bearing)

Cold load of `/home` for a user with one metric Output, sampled every animation frame
(`keynums-shift-1280-dark.json`, `keynums-shift-375-light.json`):

- 1280x900 dark: at ~1.1 s the shelf is at 193px and the run timeline card at 393px; at ~1.5 s the strip appears at
  159px and the shelf moves to 332px, the timeline card to 532px (+139px).
- 375x812 light: shelf 180 -> 311, timeline 455.8 -> 586.8 (+131px).

The executor's change (render nothing while loading) removed the collapse for accounts without metric Outputs, but
moved the same shift to every account that has them.

## Not covered here

- Share view, story fullscreen and phone stack with the flag on (prototype, HEL-2028).
- Dots in dark and tonal on a dashboard in dark were not screenshotted (dots light and tonal light cover the rules;
  the rules are theme-independent except the tonal colour mix).

## e2e run (evaluator, throwaway DB, `HELIO_PLAYWRIGHT_WORKERS=1`)

179 tests across hel1735-*, hel1665-* (all four light/dark variants), hel1749, hel1578-home-page, hel1578-home-changed-dot,
both hel1585 importers, hel1392-remount-request-burst, hel1574-shell-rail-rail-and-list, hel1780, the three hel588 specs:
173 passed, 6 failed.

- `hel1578-home-changed-dot.spec.ts` (4 tests: :111, :144, :185, :200): strict-mode violation, `getByRole('link', { name: /^Dot A/ })`
  now matches the shelf card and the new "Recently changed" row. Spec not updated for the redesign.
- `hel1578-home-page.spec.ts:61`: line 138, `Retry|Running…` button not visible after Retry. Failed 3 of 3 (once in the batch,
  twice with `--repeat-each=2`). Not root-caused.
- `hel1574-shell-rail-rail-and-list.spec.ts:181`: failed once under load, passed 2 of 2 on re-run (flake).

---

# Cycle 2 (evaluator, HEAD 4e40e100c, 2026-12-09)

Same setup: throwaway Postgres (Flyway at V156), own servers on 7462/10369, `DATABASE_URL`/`DB_USER`/`DB_PASSWORD`
exported in every e2e command, `HELIO_PLAYWRIGHT_WORKERS=1`, `HELIO_JEST_MAX_WORKERS=2`, `nice -n 19`.

## Key numbers strip (owner ruling (a), 2026-12-09)

The strip renders above the shelf (`HomePage.tsx:104`, before `DashboardShelf`). It renders nothing while loading.

| Case | timeline top | shelf top | strip height + row gap | step |
| --- | --- | --- | --- | --- |
| e2e, 375x812, light and dark | 455.8 -> 590.8 | 146 -> 281 | 111 + 24 | 135 |
| e2e, 1280x900, light and dark | 393 -> 536 | 159 -> 302 | 111 + 32 | 143 |
| own probe, 1280x900 dark (eval account, metric on shelf) | 393 -> 536 | 193 -> 336 | 111 + 32 | 143 |
| own probe, same, with `.home-keynums{margin-bottom:20px}` injected at runtime | 393 -> 556 | 193 -> 356 | | 163 (spec assertion would fail by 20) |

No-metric accounts: four of four e2e cases pass. No `.home-keynums` is rendered, and each series has one value (0px).
The page moves once, by the strip's height plus the one row gap that comes with its grid row, and nothing moves after
that. The spec scenario says "exactly the strip's rendered height (within 1px)", which does not match these numbers.
See evaluation-2.md, CR 1.

Evidence: `e2e-evidence/HEL-2030/keynums-load-{375,1280}-{light,dark}.json`; `ui-verification/c2-e2e-run.log`.

## Canvas fill layers (task 3.3)

Dots and Grain are laid over every opaque painter that was checked.

| Screenshot | Surface | Computed |
| --- | --- | --- |
| `c2-audit-sticky-grain-1280-light.png` | sticky audit header scrolled over rows | grain SVG over `--app-bg` rgb(244,242,237) |
| `c2-audit-sticky-grain-1280-dark.png` | same | grain SVG over rgb(15,14,13) |
| `c2-audit-sticky-dots-1280-light.png` | same | radial-gradient, 26px 26px |
| `c2-audit-sticky-dots-1280-dark.png` | same | radial-gradient, 26px 26px |
| `c2-tokens-pinned-dots-390-light.png` | API tokens pinned actions column (`--right` overflow) | radial-gradient, 26px 26px |
| `c2-tokens-pinned-grain-390-dark.png` | same | grain SVG over rgb(15,14,13) |

On Grain there is no visible hole in either theme.

On Dots the header shows dots, but its lattice restarts at each cell's own origin. The header row's dots sit off the
canvas grid by a fraction of a cell. This is visual judgment and is left to the skeptic. It is not a hole.

Tonal is an accepted known gap under owner ruling (b), 2026-12-09: flat fills stay. The cycle-1 measurement in
`settings-audit-tonal-1280-light-HOLE.png` (header 244,242,237 vs canvas 248,246,242) is recorded as accepted, not as a
defect.

Console: no errors in any flow above. The one 401 on `/api/auth/me` came before sign-in.

## e2e, full set (no subset)

The 18 spec files from cycle 1, plus `hel2030-home-key-numbers-load`, plus `hel1678-home-large-font` and
`hel1757-web-fonts-local` (both import the touched `hel1665-home-phone-stability` support file).

Result: **197 passed, 0 failed, 0 flaky** (20.9 min).

The screenshots under `ui-verification/` are kept in the run's evidence store (`.concertino/runs`), not committed to the repo.
