## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `7c37a7c3b9f509d7dbb9947a12b7750a6533215a`. The base was resolved live with `resolve-review-base.sh`
(main/origin) and gave `8774fe15e6ee7a8db06ec5dc82d0b065618d437e`. The diff is 11 commits and 101 non-openspec files
(65 added, 36 modified). I made no source edits. My scratch output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1968/skeptic/` and `.../HEL-1968/sk-*`.

### What I verified (with evidence)

**AC1: line counts.**
- I ran `git ls-files frontend/src/{shared,app,theme} | xargs wc -l`. No file is over 400 lines.
- Every added or modified file in the diff is at or under 400 lines. The largest are `App.shellCreate.test.tsx` (397),
  `SidebarItemList.tsx` (396), `App.test.tsx` (394) and `App.tsx` (384).

**AC2: structure only. I read the source splits myself.**
- *DataGrid.*
  - I diffed base `DataGrid.tsx` lines 421-830 (comments stripped) against the concatenation of
    `useDataGridFiltering.ts` and `useDataGridLayout.ts`.
  - The only code differences are:
    - the params and return objects
    - the two resize-callback dependency arrays, which gain a `useState` setter and two `useRef` objects (stable
      identities, so no behaviour change)
  - `DataGridHead` and `DataGridBody` have no hooks and no ref writes, are not memo-wrapped, and hold no counter.
    They therefore render exactly when `DataGrid` renders.
  - `rowClassName`, `col.cellClassName` and `col.render` are called the same number of times and in the same order.
    Under StrictMode the double-invoke moves with them.
  - I read the in-repo `render`/`cellClassName` implementations: `useDatasetRowGridEditing` (ref writes only inside
    event handlers), `tableConditionalFormats`, `useTableRows`, `HistoryRows`, `StepPreviewTable` and `SqlTab`. None
    calls a hook or mutates during render. This is unlike 3c's K3 counter.
- *MobileNavSheet (HEL-787).*
  - The diff moves the props/types, the constants, `renderCreateActionIcon`, and one contiguous hook range
    (`attemptFired` and its reset and dismiss effects) into `useMobileNavSheetCreateSession`.
  - Those moves are verbatim, including the existing `exhaustive-deps` disable.
  - The hook is called at the same point: after the overlay/drag/focus refs and before the focus-trap and overlay
    effects. Nothing else in the component changed.
- *App.tsx.* `useAppShellLifecycle` is a verbatim move of the contiguous effect run, with the same position and the
  same dependency arrays.
- *SidebarItemList, appearance and sessionModuleStateAllowlist.* I ran a line-preservation check: every non-blank base
  line appears in the union of the new files. The only "missing" lines are declarations that are now `export`ed, plus
  Prettier re-wraps.

**AC3: the evidence the ticket requires.**
- *Gates.* I ran these myself at HEAD:
  - `npm run typecheck`, `npm run lint` (zero warnings) and `npm run format:check`: all exit 0.
  - Full jest (3 workers, nice 19): 1084 suites and 11350 tests, all passed.
- *Jest title multiset.* I diffed my run's `ancestorTitles > title` set against `evidence/jest-titles-base.txt`. The
  only differences are:
  - +4 `MobileNavSheet under StrictMode` titles
  - the reduced-motion guard title moving from `theme.css` to `theme.appearance.css` and `theme.base.css` (-1/+2)

  Nothing was lost.
- *Byte-identical production CSS.* I built the frontend at HEAD. I also built at base in a `git worktree add --detach`
  under scratch (node_modules symlinked, worktree removed afterwards).
  - Twelve CSS assets were emitted at both commits, and all twelve are byte-identical (`cmp`), including size.
  - For example, `app.css` is 310152 bytes at both commits.
- *Stylesheet readers.* I grepped every reader of `theme.css`, `App.css` and `DataGrid.css` under frontend/, scripts/
  and e2e/.
  - Each one now goes through `readCssWithImports`, or (the focus-ring and elevation guards) walks the full corpus.
  - No guard reads an import-only entry raw.
  - The e2e and scripts references are comments only.
  - `node scripts/check-tokens.mjs` is OK.
- *Mocks in split test parts.* Each part repeats the base `jest.mock` paths and delegates to import-free factory
  modules.
  - I diffed the base inline factory bodies against `app/test/AppMockFactories.tsx`: identical apart from two comments.
  - The recorded removal, return-`{}` and fresh-`jest.fn()` red arms (`pin-red-mock-delegation.txt`,
    `mock-identity.txt`) cover every mocked path.
- *Export surface.* `exports-base.txt` and `exports-head.txt` are byte-identical (checker-based). Typecheck is green,
  and no non-split importer changed.
- *StrictMode.*
  - `hooks-seq-and-dom-red.txt` shows hook-call sequences identical after expanding each K2 hook.
  - `MobileNavSheet.strictMode.test.tsx` passed in my jest run. Its recorded red arm (deleting the reset effect, which
    gives 2 `onClose` calls) shows it is sensitive to the interlock.
  - `dom-compare.txt` reports the same 113 StrictMode base failures at head as at base. The DOM probe has a recorded
    red arm.
- *e2e.* I started servers with `start-servers.sh` (lane DB) and `assert-phase.sh servers` returned PASS. Under
  Playwright (2 workers) these passed:
  - `hel1065-pin-toggle-css-fixes`
  - `hel1080-dataset-row-grid-live`
  - both `hel773-top-anchored-mobile-nav-sheet-*` specs

  Result: **20/20 passed**. The executor's full selected batch (142 specs) and the evaluator's mobile-nav run are
  recorded; I rely on them for the rest.

**AC4: HEL-787.** Covered above: verbatim K2 range, unchanged hook order, a committed StrictMode test with a red arm,
and the mobile nav e2e green.

**AC5: the four citation repoints.** I read each target line at HEAD:
- `DESIGN.md:1988` points at `DashboardListSections.tsx:45`, which is `aria-label={isCreateMode ? ... : "Add dashboard"}`
  on the `+` IconButton. Correct.
- `DESIGN.md:1990` points at `DashboardList.tsx:266`, which is `label: "New dashboard"` in the CTA of the
  "No dashboards yet" EmptyState. Correct.
- `hel1003...spec.ts:141` points at `DashboardList.controls.css:278`, which is
  `.dashboard-list__item-row:focus-within .popover.actions-menu` (the reveal rule). Correct.
- `contrast-audit.md:212` points at `DashboardList.rows.css:89`, which is `background: var(--app-error-surface)`. Its
  base rule sets `color: var(--app-error)`, a same-intent pairing, and it is the file's only `--app-*-surface`
  background. Correct.
- The extra repoint at `useResourceIndexing.ts` points at `useAppShellLifecycle.ts:112`, the `fetchDashboards()`
  dispatch. Correct, and required because that code left `App.tsx`.

**UI / design judgement.**
- *Capture.* I ran a fresh head pass of the executor's scratch Playwright capture: 60 screenshots covering light and
  dark, 1280x800 and 390x844, home, dashboard, the DataGrid sort/pin/resize/filter, the phone nav sheet
  (open/drag/create) and settings.
- *Pixel compare.* I compared them against the executor's base pass `shots/gb-b`:
  - 32 are pixel-identical.
  - The 28 that differ are confined to the noise regions the executor documented: Home's live clock text ("11:31")
    and timeline/chart, single anti-aliased pixels at the search box, and 1-30 px glyph edges.
  - No difference is localised to a component that was split.
- *Screenshots I looked at.* I opened `dark-desk-08-grid-pinned`, `light-phone-03-sheet-open` and
  `light-phone-01-home`. The pinned-column divider, the header glyphs, the sheet's top anchoring, the Share secondary
  buttons and the active dot all render as expected in both themes.
- *Conclusion.* The production CSS is byte-identical, so there is no visual change to judge. Light/dark parity is
  unchanged.

### Verdict: CONFIRM

### Non-blocking notes
- Hook naming. `useDataGridFiltering` also owns column/density resolution, scroll edges, measured widths, pinned
  offsets and windowing. `useDataGridLayout` owns keyboard navigation and resize. Both names undersell their contents.
  The doc comments explain them, so this is a naming nit only.
- `SourcePreviewSkeleton.tsx:6` cites `DataGrid.css:34-39` for `max-height: 320px`. That was already stale at base:
  the rule was at :102, and is now at `DataGrid.frame.css:102`. Design D5 asked the executor to check this citation,
  but `citations.txt` does not list it under "stale at base, left". It should go into the same follow-up triage as the
  other stale-at-base citations.
- The visual base pass (`gb-b`) was captured by the executor, by checking out base `frontend/src` in the lane
  worktree. I did not re-capture base myself. I rely on the independently reproduced CSS byte identity, plus my own
  fresh head pass compared against it.
- Gate-defect check: no report I drilled into discloses unsound evidence mtimes, and no conclusion here rests on mtime
  ordering.
