## Context

Base: `origin/main` 8774fe15e (3a HEL-1965, 3b HEL-1966, 3c HEL-1967 merged). Scope rule (sub-wave 3d): every tracked
file over 400 lines (`git ls-files` + `wc -l`) under `frontend/src/shared/`, `frontend/src/app/` and
`frontend/src/theme/`, excluding generated jest snapshots and JSON fixtures (none in scope is over 400). Measured at
8774fe15e: 20 files, 14,113 lines, identical to the parent inventory's 3d group at 64a64faed (3a-3c touched only four
small guard tests in this area, none of the 20). `landing/landing.css` (615) is outside these folders and belongs to
3e.

The 20 files (lines at base; `S` = `shared/`, `A` = `app/`, `T` = `theme/`):

- Source (6):
  - components: `S/ui/DataGrid.tsx` 1303 (types/constants/pure helpers :29-420, one ~880-line `DataGrid` component from
    :421), `S/chrome/SidebarItemList.tsx` 519 (`SidebarItemList` :122-~504, `renderItemText` :505),
    `A/App.tsx` 469 (`AppShell` :59-~399, `App` :402, `ShareDialogHost` :443), `S/chrome/MobileNavSheet.tsx` 465
    (HEL-787: constants, `renderCreateActionIcon`, one ~367-line `MobileNavSheet` component from :98).
  - pure functions: `T/appearance.ts` 671 (defaults/fallbacks, colour math, surface/text resolvers, focus-ring
    derivation :353-480, accent-text derivation :482-596, selection/accent-strong/accent tokens :597-671). Mocked by
    path in `DashboardAppearanceEditor.test.tsx` and `DashboardAppearanceEditor.placement.test.tsx`.
  - data: `S/session/sessionModuleStateAllowlist.ts` 449 (one exported array `MODULE_STATE_NOT_USER_DATA`, read by
    `S/session/sessionResetGuard.test.ts`).
- CSS (3): `T/theme.css` 741 (imported by `main.tsx` and `landing/landing.ts`; largest block `:root` :81-249),
  `A/App.css` 618 (`App.tsx`), `S/ui/DataGrid.css` 853 (`DataGrid.tsx`).
- jest tests (11; `hdr` = lines before the first top-level `describe`, `d` = top-level describes, `m` = top-level
  `jest.mock` calls): `S/ui/DataGrid.test.tsx` 2078 (hdr 34, d 25, m 0), `A/App.test.tsx` 1406 (272, 1, 11),
  `T/focusRingTokenGuard.css.test.ts` 863 (114, 4, 0), `A/dashboardMeta/DashboardMetaRow.test.tsx` 543 (100, 6, 2),
  `S/chrome/MobileNavSheet.test.tsx` 532 (142, 1, 0), `T/elevationTokenGuard.css.test.ts` 467 (383, 1, 0),
  `S/chrome/SidebarItemList.test.tsx` 446 (34, 9, 0), `A/dashboardMeta/DashboardRefreshLine.test.tsx` 440 (51, 3, 2),
  `S/ui/Modal.test.tsx` 428 (48, 1, 0), `T/tokenContrastGuard.css.test.ts` 415 (231, 3, 0), `T/appearance.test.ts` 407
  (58, 5, 0).

No snapshot assertions in the 11 (measured: no `toMatch*Snapshot`). jest maps `\.css$` to `src/test/styleMock.js`, so
only Vite and tests/scripts that read a stylesheet by path see CSS text. There is no `test/` folder under `shared/`,
`app/` or `theme/` today.

Prior art, binding as the method: 3a, 3b and 3c archives (`openspec/changes/archive/2026-12-03-split-frontend-src-files/`,
`-split-pipelines-state-files/`, `-split-pipelines-ui-dashboards-sources/`, design D1-D7, D4a and the 3c evaluation-3
StrictMode findings) and their proof scripts (main checkout `.concertino/runs/HEL-1966/evidence/scratch/`,
`.concertino/runs/HEL-1967/evidence/`, the parent wave's run `evidence/scratch/`), and
`frontend/src/test/readCssWithImports.ts`. This design restates every rule it relies on so it can be judged alone;
where it adds to 3c it says so ("new vs 3c"). `driver-brief.md` (this directory) binds every sub-agent.

## Goals / Non-Goals

**Goals:**
- Every one of the 20 files at or under 400 lines (`wc -l`, after Prettier); every NEW file at or under 400 lines.
- Zero behaviour and visual change, proven by D6 (which replaces red-first for this pure refactor, C12), including under
  React StrictMode.
- Every original module path keeps its export surface; no production importer outside the split files changes.
- HEL-787: `MobileNavSheet.tsx` split with its gesture / focus-trap / session-flag interlock order and shared state
  unchanged (D2 MobileNavSheet ruling).
- The four owner-ruled stale citations point at the rule each means (D5).

**Non-Goals:**
- Changing any test title, describe chain, hook, timeout, body or assertion, except the counted R1
  `readFileSync` -> `readCssWithImports` substitutions D3 requires (standing constraint C8).
- Fixing a bug or flake found while splitting (raised to the orchestrator as follow-up triage).
- `PanelCreationModal.tsx` (its duplicate focus trap is follow-up triage if confirmed); every over-limit file outside
  scope (3e). A name-pin edit outside scope is line-neutral or shorter and never makes an over-limit file longer.

## Decisions

1. **Scope: the 20 files.** The PR lists them with before/after counts.

2. **Source modules: the original path is the facade; code moves into siblings.**
   - **Facade rule (all 6).** Each original keeps its path and every export (value and type), re-exporting what
     moved. New modules are siblings in the same folder named `<stem><Topic>.ts(x)`; a new name must not equal any
     existing path (checked with `git ls-files` before creating). No new module value-imports its facade (no cycle
     through the facade). Every production importer keeps importing from the original path (zero importer changes,
     D6c); only the facade and its own new siblings import a new sibling path.
   - **Verbatim edits only.** Moved code is byte-identical except: an added `export` on a moved declaration; import
     lines (facade re-export lines count as import lines); comment rewordings where a comment cites a moved line
     number; and the plumbing the component and data classes allow below. Every non-import difference is listed in
     `evidence/allowed-diffs.txt`. No lint-disable comment is added.
   - **Module state.** Module-level state (a `let`, a mutable container, a module-scope cache/counter) stays in exactly
     one module. Any column-0 declaration `sessionResetGuard.test.ts` detects in a moved range is reported before
     moving, never silently added to the allowlist; the guard stays green. If moving a declaration changes the
     `id` the guard keys it by (e.g. a path-qualified id), the allowlist entry is repointed to the same entry with the
     new id and the change is listed in `name-pins.txt` with a red proof (remove the entry: guard goes red).
   - **Pure-function class: `T/appearance.ts`.** Whole top-level declarations move, grouped by topic with every
     private helper beside its only users, e.g. colour math (`parseHexColor` .. `getContrastRatio`, `blendColors`,
     `toRgbString`, `getRelativeLuminance`) to `appearanceColor.ts`; focus-ring derivation (:353-480) to
     `appearanceFocusRing.ts`; accent-text, selection, accent-strong and accent tokens (:482-671) to
     `appearanceAccent.ts` (or a better-fitting topic split, each part at or under 400). Defaults/fallbacks and
     surface/text resolvers may stay in the facade. A private helper used by two siblings is exported from one and
     imported by the other (an added `export`, listed). Because the two `jest.mock("../../../theme/appearance", ...)`
     tests intercept only the facade, exactly as base intercepted only external calls, no sibling imports the facade
     (internal calls stay un-intercepted, as at base). `applyAccentTokens` (DOM writer) moves verbatim with its
     group.
   - **Data class: `S/session/sessionModuleStateAllowlist.ts`.** The array's entries move verbatim, in order, into
     two or more sibling arrays (`sessionModuleStateAllowlist<Topic>.ts`, cut between entries, never inside one, at a
     comment-group boundary when one exists), and the facade declares
     `export const MODULE_STATE_NOT_USER_DATA: readonly { id: string; reason: string }[] = [...partA, ...partB];` with
     the original type annotation and its leading doc comment verbatim (a plumbing hunk, listed). Proof: D6(e)
     deep-equals the array (order included) at base and head; `sessionResetGuard.test.ts` green; red once by deleting
     one entry from a part (guard red).
   - **Component class (new rules vs 3c in bold): `S/ui/DataGrid.tsx`, `S/chrome/SidebarItemList.tsx`, `A/App.tsx`,
     `S/chrome/MobileNavSheet.tsx`.** Each exported component stays DEFINED in its original file (props interface,
     display name, any `memo` unchanged). Three extraction kinds are allowed, nothing else:
     - (K1) Module-level non-component declarations (types, constants, pure functions, e.g. `computePinnedOffsets`,
       `formatCell`, `deriveColumns`, `DRAG_DISMISS_THRESHOLD_PX`, `FOCUSABLE_SELECTORS`, `slugifyHeading`) move
       verbatim to a sibling. Exported ones keep their export via the facade. A non-exported module-level function
       that renders JSX (`renderItemText`, `renderCreateActionIcon`) is K1 (a plain function, not a component).
     - (K2) **Helper hook.** A contiguous range of the component body (hook calls and the declarations between them)
       moves verbatim into `use<Component><Topic>` in a sibling and is called at exactly the point the range ran,
       unconditionally, so the order of React hook calls is unchanged. Its parameters are exactly the identifiers the
       range reads and does not declare, each with the SAME name (destructured `{ a, b }`), and it returns exactly the
       identifiers the rest of the component reads, destructured back under the same names, so the moved body text is
       byte-identical. Dependency arrays are verbatim; the only allowed change inside a moved body is appending a
       parameter whose identity is PROVEN stable at base (a `useState`/`useReducer` setter, a `useRef` object, the
       store `dispatch`) to a dependency array when `react-hooks/exhaustive-deps` newly reports it, each listed with
       its proof; any other new identity is forbidden and that range stays in the component.
     - (K3) **Presentational subcomponent.** One contiguous JSX element at one position moves verbatim into a function
       component in a sibling that calls NO hooks, receives exactly the identifiers the element reads as props with
       the SAME names, is not `memo`-wrapped, and is rendered as `<Sub a={a} ... />` at the same position (a `key`
       stays verbatim on `<Sub key={...}>`; refs pass through as props of the same name; conditionals stay in the
       parent). **New vs 3c: a K3 element may NOT contain any render-time side effect or render-time call of a prop
       whose result depends on call count or order: no mutable counter/index read-modify-write (`i++`, `+=`), no ref
       `.current` write, no call to a parent-closure function that mutates anything, and no `.map` callback that
       mutates outer state. Such an element stays in the parent (3c's `rowIndex++` regression).** The executor records
       the static audit per K3 (`evidence/strictmode-audit.txt`: every identifier the element reads, classified as
       value / handler / render-time call, and for each render-time call whether it is pure).
     - A K2 range MAY contain `useState`/`useReducer`/`useRef` calls (still the same fiber; D6(e2) proves hook order).
       A K2 range cannot include a callback that closes over an identifier the component declares later. **New vs 3c:
       any render-time (outside effect/callback) mutation in a K2 range (a ref `.current` write during render, a
       module/outer counter) is listed in `strictmode-audit.txt`; K2 keeps it in the same render, same order, so it is
       StrictMode-equivalent by construction, but it is named and covered by D6(e4).**
     - Forbidden: moving `useState`/`useReducer`/`useRef` into a K3 subcomponent, adding or removing
       `memo`/`useCallback`/`useMemo`, changing a `key`, wrapping or unwrapping elements, changing a dependency array
       except as K2 allows, changing a `useId` call's position relative to other `useId` calls. Every K2/K3 shell is a
       plumbing hunk in `allowed-diffs.txt`.
     - **`App.tsx` ruling.** `App`, `AppShell` and `ShareDialogHost` stay defined in `App.tsx` unless measurement
       shows `AppShell` alone cannot fit under 400 with K1/K2 moves; `PUBLIC_DASHBOARD_VIEWER_PATH` and any other
       module-level constant is K1. `import "./App.css"` stays in `App.tsx` (side-effect import order unchanged: the
       facade keeps its side-effect imports in their base order, and no new sibling adds a CSS import).
     - **`DataGrid.tsx` ruling.** `import "./DataGrid.css"` stays in `DataGrid.tsx`. The exported constants
       `FRAME_FILTER_COLLAPSE_THRESHOLD_PX`, `GRID_MIN_USABLE_HEIGHT_PX`, `VIRTUALIZATION_ROW_THRESHOLD`,
       `computePinnedOffsets`, `formatCell` and the `ColumnDef` type move (K1) and are re-exported. The component body
       is reduced by K2 hooks (e.g. column sizing/resize, sort/filter derivation, virtualisation, keyboard navigation)
       and, only where the D2 K3 audit permits, K3 subcomponents (header row, filter row, pager). Expect several
       siblings; every one at or under 400.
     - **`MobileNavSheet.tsx` ruling (HEL-787).** HEL-787's seams (drag gesture hook, focus-trap hook, create-session
       lifecycle hook) are candidates, applied only as K2 ranges. Before cutting, the executor maps the interlock in
       `evidence/mobilenav-interlock.txt`: every hook in base order, every ref/state the drag gesture, focus trap and
       session flag share, and every effect's dependency array and cleanup. A K2 range is allowed only if it is
       contiguous in the base body (no reordering of hooks or effects to make a "clean" hook); if the three concerns
       interleave in base order, they are split only at contiguous boundaries (several smaller hooks, or one combined
       hook), never reordered. Shared refs/state are declared where they were declared at base and passed by the same
       name. Measured at the design gate: the pointer handlers (`handlePointerDown/Move/Up`, :274-300) are plain functions
       declared after `if (!open) return null` (:272) and close over `dragY` and the refs, so they are NOT part of
       any K2 range (a hook cannot follow the early return); only the drag `useState`/`useRef` declarations (about
       :111-113) are K2-movable for the "drag gesture" seam, and the handlers stay in the component. Proof: D6(e2) hook
       sequence, D6(e3)/(e4) DOM identity with and without StrictMode over
       `MobileNavSheet.test.tsx`'s parts and every related test, the mobile nav e2e specs (D6h), and the dedicated
       StrictMode render (D6e4).
     - Proof: D6(e2) hook sequence, D6(e3) rendered-DOM identity, D6(e4) StrictMode DOM identity.
   - Alternative considered: moving importers to new paths and dropping facades. Rejected (many importer edits, larger
     review surface, re-routes `jest.mock` interception of `theme/appearance`).

3. **CSS: ordered parts behind the original file, cascade unchanged, readers repointed** (3a-3c D3, restated).
   - Each of the 3 stylesheets keeps its path and becomes an import-only entry: at most one header comment, then one
     `@import "./<Stem>.<topic>.css";` line per part in source order, and NO rules (a rule after `@import` lines hides
     its prelude from `focusRingTokenGuard`'s `extractRules` and `test/cssHoverGating.ts`'s `parseRules`). Parts are
     siblings `<Stem>.<topic>.css` (names checked free); each starts with a comment or a rule, never `@import`.
     Rules, selectors, declarations and comments move verbatim (stylesheet comments are NOT reworded). Cut points
     fall between top-level rules or at-rule blocks, never inside one, and never separate rules a guard groups
     together (`focusRingTokenGuard` groups by `${relFile}::${selectorBase}`: every rule of one selector base, its
     `:focus-visible` and its `@media (hover: hover)` variant stay in one part; `reducedMotionScopeGuard`'s
     `missingOffTwins` pairs each `@media (prefers-reduced-motion: reduce)` `:root:not([data-motion])` rule with its
     `:root[data-motion="off"]` twin in the SAME file, so each such block and its Off twins stay in one part). R1 sites
     are matched by text, not by base line number, once anything above them has moved. A part's header comment carries no
     token-like literal (`#hex`, `gap:`, `padding:`, `box-shadow:`).
   - **`theme.css` (new vs 3c).** Its `@font-face` blocks use `local(...)` sources only at base (no `url(`); any
     relative URL a part carried would stay valid because parts are siblings in the same folder, and D6(f)'s built-CSS
     compare covers it either way. Both
     importers (`main.tsx`, `landing/landing.ts`) keep importing `theme.css`.
   - **Reader inventory (measured at base by the design gate; the executor re-confirms in `name-pins.txt`).** Every
     hit on the three paths gets exactly one of three dispositions:
     - **(R1) Text reader by path -> repoint to `readCssWithImports(<same path expr>)`** (TS jest readers only; no
       non-jest file reads these stylesheets by path at base). The jest text readers, cited by READ site (the substitution
       site; a path declaration is not a read site): `app/App.css.test.ts:5`, `app/shell/shell.css.test.ts:4` (its
       `read` wrapper, which also reads unsplit shell stylesheets: for those the substitution is a no-op, they have no
       `@import`; the wrapper's two `App.css` uses at :6 and :98 are covered by it),
       `features/dashboards/tabs/ui/DashboardTabBar.css.test.ts:14`, `features/home/ui/HomePage.css.test.ts:83`,
       `features/panels/ui/PanelContent.metricSecondaryText.css.test.ts:10`,
       `features/panels/ui/grid/panelGridConfig.test.ts:61`, `theme/theme.css.test.ts:16`,
       `theme/appearance.paletteSync.test.ts:8`, `theme/appearanceTokens.css.test.ts:8`,
       `theme/panelReadableTones.css.test.ts:6`, `theme/themeParityGuard.css.test.ts:205`,
       `theme/accentTextSourceSyncGuard.css.test.ts:102, :307, :313, :325` (4 reads),
       `theme/tokenContrastGuard.css.test.ts:161`,
       `theme/focusRingTokenGuard.css.test.ts:64, :72, :840`, and `shared/ui/DataGrid.test.tsx:136, 381, 1004, 1202,
       1330, 1535, 1563, 1603` (8 reads of `DataGrid.css` inside describe/test bodies). Any further reader the
       executor's own search finds is added with the same handling. The substitution is
       `readFileSync(<same path expr>, "utf8"|"utf-8")` -> `readCssWithImports(<same path expr>)` plus its import
       line; where a file reads through its own small wrapper (e.g. a `read(...)`/`body(...)` helper), the
       substitution happens once inside that wrapper. Each R1 site is shown red once: plant the guarded violation,
       or remove the asserted rule/token, in a MOVED part (the test fails with the repoint, and the pre-repoint
       reader is shown to read only the import-only entry).
     - **(R2) Walk -> no code change, record + prove.** A reader that walks every `*.css` file (e.g.
       `scripts/check-tokens.mjs` :149-173, `elevationTokenGuard`'s walk, `focusRingTokenGuard`'s surface walk) picks
       up the parts automatically: base and head outputs are identical (for `check-tokens.mjs` its full report), any
       count threshold the walk asserts (e.g. "not an empty or truncated set", ">= 9 literal surfaces") is recorded in
       `name-pins.txt`, and the walk is shown red once (for `check-tokens.mjs`: plant an undefined `var(--x)` in a
       moved theme part).
     - **(R3) Comment or label only -> no code change, recorded.** `scripts/fonts/fallback-metrics.py` (fetches fonts
       over the network, never opens `theme.css`), `frontend/pwa-assets.config.ts:12` (comment), and the e2e support
       files and specs (`e2e/support/stateContrast.mjs`, `settleTransitions.ts`, `touchTargetProbe.ts`,
       `hel1735-feature-hover.ts` (`:78` `rule:` is a label), `stateContrast-selftest/composite-cases.mjs`,
       `focusPresenceProbe/*`, `state-surface-contrast-guard/*`, `focus-presence-guard.spec.ts`,
       `hel520-focus-presence-guard.regression.spec.ts`, `hel1756-popover-viewport-fit-appearance-editor.spec.ts`)
       mention the files only in comments or label strings. Line citations among them follow D5 (stale at base:
       left, triaged; live: updated).
     - **Forbidden:** adding an import resolver (or any code change) to a file that does not read a stylesheet by
       path.
   - **Collision with split test files (new vs 3c, standing constraint C8).** Three files being split also read a
     split stylesheet: `DataGrid.test.tsx` (8 sites), `focusRingTokenGuard.css.test.ts` (3 sites),
     `tokenContrastGuard.css.test.ts` (1 site). In these, the R1 substitution is the ONE permitted edit to a test body
     or header helper: exactly 12 substitution sites (8 + 3 + 1, or fewer if a site sits in a shared wrapper, in which
     case the exact count after wrapping is stated), plus their import lines, each listed in `allowed-diffs.txt` with
     the expected count; any other body change remains forbidden. Order of work (D7): the stylesheet commit (CSS
     parts + every R1 repoint, applied to these three files while still UNSPLIT) lands BEFORE their test split. D6(b)
     then runs its parity for these three files against the post-stylesheet commit, and separately the stylesheet
     commit's diff of these three files is shown (by a scratch script, output in `evidence/r1-substitutions.txt`) to
     consist of exactly the counted substitutions and import lines. For the other eight split test files D6(b) runs
     against base 8774fe15e. Every D6(a) title stays unchanged by the substitution.
   - **Guard partition.** Before cutting, list which hover guards (`featureHoverGating.css.test.ts` walk,
     `test/cssHoverGating.ts` lists, any `shared`/`app`/`theme` walk) scan each original; every part is scanned by
     exactly the guard(s) that scanned its original (walks pick up siblings automatically; an explicit file list gets
     every part added, and any "N stylesheets" count updated). Shown before/after, red once per guard kind.
   - **Path-keyed inclusion/exclusion follows to the parts (new vs 3c).** Any inclusion or exclusion keyed on an
     original path (equality, `endsWith`, `includes`, a list, a regex) must cover the entry plus every part, or read
     the entry via `readCssWithImports`, so scope is unchanged. Known: `theme/accentTextSourceSyncGuard.css.test.ts:72-79`
     walks every stylesheet EXCEPT `theme.css` (`full !== THEME_CSS_PATH`) collecting inline accent tints; after the
     split every `theme.<topic>.css` part would enter that walk silently (green, because theme.css has no matching
     tint today). The exclusion is re-pinned to exclude every theme part (e.g. a dirname + `theme.` prefix test, or an
     explicit list of the entry and its parts), with a red proof: plant a matching
     `background: color-mix(in srgb, var(--app-accent) N%, ...)` in a theme part and show it is ignored with the
     re-pinned exclusion and collected without it. Also confirm its self-test (:324-344, regex-replace on the full
     theme text) runs against the concatenated text (R1) and still matches. Any further path-keyed inclusion or
     exclusion found gets the same handling, listed in `name-pins.txt`.
   - **Allowlist / exception pins follow their rule to the part, then red once:** `elevationTokenGuard`
     `BOX_SHADOW_EXCEPTIONS` and any per-file exception/baseline (including entries built from a TEMPLATE, as 3c's
     DashboardList part paths are: grep identifiers and stems, not only full paths), `tokenAuditSweep`
     `SWEPT_FILES`/`SPACING_BASELINE`, `motionTokenGuard`, `reducedMotionScopeGuard` (generates one title per file with
     a reduced-motion block: `theme.css` has two such blocks, so a per-part title change is possible; if so the
     computed added/removed title set is declared in `jest-titles-compare.txt` BEFORE the head run per D6a),
     `themeParityGuard`, `tokenContrastGuard`, `accentText*Guard` and any other list keyed on these 3 paths. Each
     re-pin is listed in `name-pins.txt` with its red proof.
   - Proof (D6f): (1) concatenation of the parts in `@import` order is byte-identical to the base file, except at most
     one header comment per part; (2) parser parity: `extractRules` and `parseRules` over entry-plus-parts yield the
     same multiset of selector preludes as base, red once on a scratch "imports followed by a rule" entry; (3) the
     production build's emitted CSS is byte-identical at base and head after stripping asset hash names, AND the
     emitted CSS asset list (names minus hash, sizes) is identical.

4. **Tests: split by describe group into `<stem>.<topic>.test.ts(x)`; D4 + D4a for all 11 files** (3b/3c D4 and the
   owner-ruled D4a, restated).
   - **Boundaries.** Top-level `describe` blocks where they suffice. A describe too big for one part is RE-OPENED in
     each part that holds some of its tests, header byte-identical; inside, cuts fall between nested describes, else
     between `it`/`test` calls, keeping order. The original path keeps the first group. Any call rooted at
     `it`/`test` (`.each`, `.skip`, `.only`, `.todo`) is a test leaf. New names must not equal an existing path (e.g.
     `A/` already has `App.css.test.ts`, `AppShell.*` files may exist: checked). Ownership is never parsed from names:
     `evidence/split-map.txt` lists every head test file in scope with its base original and every helper module with
     its one original.
   - **Moved once to NEW helper modules** under a new `test/` folder of the area (`shared/test/`, `app/test/`,
     `theme/test/`), named `<OriginalStem>MockFactories.ts` (factory bodies only) and `<OriginalStem>Fixtures.ts(x)` /
     `<OriginalStem>Helpers.ts(x)`; never a pre-existing module, never copied, created only when the file has something
     to move: (i) every FILE-level declaration that is never reassigned anywhere in the file (constants, fixtures,
     pure helpers, types, and the guard tests' data tables, e.g. `elevationTokenGuard`'s exception list,
     `tokenContrastGuard`'s pair tables), including those a hook or a `jest.mock` factory reaches, EXCEPT
     `jest.mocked(...)` handles, when two or more parts use it (one used by one part stays in that part); **new vs
     3c: a guard test whose header alone exceeds what fits beside its tests (`elevationTokenGuard` hdr 383,
     `tokenContrastGuard` hdr 231) may move a single-part-used data table to its helper too, to make the part fit;
     each such move is listed**; and (ii) the BODY of every `jest.mock` factory of a file that gets split, verbatim, as
     an exported zero-parameter function whose body is `return <the factory's returned expression>;`. Both verbatim
     apart from the added `export`/function shell and import lines, each shell listed in `allowed-diffs.txt`.
   - **Helper placement guards (new vs 3c).** Before creating `shared/test/`, `app/test/`, `theme/test/`, confirm every
     guard that walks these folders skips or tolerates a `test/` directory (`sessionResetGuard`,
     `modalDialogRegistry.guard`, `failClosedRoleGuard`, any whole-tree CSS/TS walk); record each in
     `name-pins.txt`. A guard test that reads its OWN data by relative path or `__filename` keeps working (checked).
   - **Stays in every part, verbatim and in base order:** each `jest.mock(<path>, ...)` call as one statement
     delegating to the helper, e.g. `jest.mock("../x", () => require("./test/AppMockFactories").xMock());` (path
     argument byte-identical to base; a factory-less automock stays factory-less; a `jest.mock` line is never
     omitted from a part); every other `jest.*` call; every hook; every mutable binding (a `let`, or any binding
     reassigned anywhere in the file); every describe-scoped declaration (in place, never hoisted); every bare call
     statement other than `describe`/`it`/`test`.
   - **Allowed omission.** A declaration otherwise repeated may be omitted from a part only when ALL hold: it is not a
     hook, `jest.*` call or bare call statement; no repeated hook, bare call or `jest.mock` factory in that part
     reaches it; and no test in that part uses it. Required when repeating it would leave it unused (lint at
     `--max-warnings=0`). Every omission is listed per part and scope in `evidence/serial-check.txt`.
   - **Mock-handle identity.** A `jest.fn` that a test or hook reconfigures must be the same instance the mocked module
     exports in that test file. `const xMock = jest.mocked(x)` handles stay in each part that uses them, or move to a
     fixtures helper that is NOT a factory module. A factory module imports nothing that resolves to any path the
     original mocks (dependency walk in `evidence/mock-identity.txt`). A base file-level `mock`-prefixed const passed
     INTO a factory is created inside the helper's factory and read back via `jest.requireMock(<path>)`, each such
     rewiring listed per handle. `App.test.tsx` (11 mocks, header 272) is the main D4a case.
   - **Shared mutable state / cross-describe leakage.** Checked per file before choosing boundaries; tests that read
     state another test or describe wrote stay in one part. If a file's tests only pass because of leaked state, those
     describes are regrouped verbatim into one part (no new setup) and the finding raised as follow-up triage.
   - **Header budget.** Before cutting, each file's header declarations are classified and the per-part repeated line
     count recorded in `serial-check.txt`; every part at most 400 lines after Prettier. If a part cannot fit one test
     group under 400, stop and escalate (never trim, never add a lint-disable).
   - **Network guard.** Any of the 11 files in `test/networkGuard.ts` `NETWORK_ALLOWLIST` (checked) has every part
     added under the same rule (listed, red once); otherwise no edit, and full jest green proves no unmocked request.
   - **Helpers are never tests:** names do not match `testMatch` (`*.test.ts(x)`), `jest --listTests` at head lists no
     helper, they contain no `describe`/`it`/`test`/hook call.
   - **Proof the delegated mocks still intercept (red arms in scratch copies, reverted):** (1) per original and each
     distinct mocked path, delete ONE delegating `jest.mock` line from ONE part: that part goes red (a path whose
     removal turns nothing red is reported, with the base file shown equally insensitive); (2) make one helper factory
     return a different value: a part goes red; (3) re-declare one reconfigured handle as a fresh `jest.fn()`: red or
     the identity probe fails. Identity probe: `jest.requireMock(path).fn ===` the handle as the part obtains it.
     Outputs in `evidence/pin-red-mock-delegation.txt`, `evidence/mock-identity.txt`; `jest --listTests` shows no
     helper collected.

5. **Name pins are searched before each file moves, and repointed, never blinded.**
   - Before moving any file, grep its basename, stem and path (and identifiers a guard keys on, and template
     fragments such as `` `${...}.css` `` builders) across `frontend/`, `scripts/`, `e2e/` (specs AND `e2e/support/`),
     `.github/`, `package.json`, `.husky/`, `DESIGN.md`, `CONTRIBUTING.md`, `MISTAKES.md`, `docs/`; record each hit
     and its handling in `evidence/name-pins.txt`, including `jest.mock(` of each original path. Comments naming a file
     without a line number stay (the facade/entry still exports/imports everything). Line-number citations INTO a
     split file are updated to `<part>:<new line>` (line-neutral where the citing file is itself over 400) with
     evidence the cited line's text is byte-identical; a citation already stale at base (outside the four ruled
     below) is listed "stale at base, left" and raised as follow-up triage (measured at the design gate as stale at
     base: `theme.css:213/216` -> `App.css:424`; DESIGN.md and `focusRingTokenGuard.css.test.ts:208` -> `App.css:43`;
     `Toast.tsx:292` -> `theme.css:279-287`; `DashboardList.controls.css:255` -> `theme.css:340`;
     `focusPresenceProbe/readers.ts:8` -> `theme.css:449`; the executor checks `SourcePreviewSkeleton.tsx:6` ->
     `DataGrid.css:34-39`, near-current, and updates it if live). Precedence: a LIVE line citation INSIDE a moved
     stylesheet's comment is updated (D5 wins over D3's "comments not reworded", the one allowed comment edit, listed
     in `allowed-diffs.txt` and excluded from the D6f concatenation check by name); none exists at base. Historical records
     (`openspec/changes/archive/**`, `docs/superpowers/**`) are left alone.
   - **The four owner-ruled stale citations (doc/comment only, after this PR's own splits land).** For each, the
     executor identifies the rule/element the surrounding text describes, finds its current location, and repoints
     the citation to it, recording in `evidence/citations.txt` the old citation, what the text means, the new
     `file:line`, and that line's text:
     - `DESIGN.md:1988` cites `DashboardList.tsx:210` for the always-present `Add dashboard` button
       (`aria-label="Add dashboard"`), and `DESIGN.md:1990` cites `DashboardList.tsx:321` for the hero empty-state
       CTA. After 3c, `DashboardList` is split; point each at the line that renders that control (whichever
       `features/dashboards/ui/DashboardList*.tsx` file holds it).
     - `e2e/hel1003-actions-menu-keyboard-reach.spec.ts:141` cites `DashboardList.controls.css:244` for the
       `:focus-within` rule that reveals the actions wrapper; point it at that `:focus-within` rule.
     - `docs/contrast-audit.md:212` cites `DashboardList.rows.css:78` in a list of cross-intent-pairing exemplars;
       point it at the rule the list item means (the executor states from the surrounding table which declaration it
       is and verifies the cited line holds it).
     If a citation's intended rule cannot be identified unambiguously from its surrounding text, stop and escalate
     with the candidates rather than guessing. Line counts of these files must not grow past 400 where they are
     already under it (they are docs/specs; `DESIGN.md`/`contrast-audit.md` are not source and not in the file-length
     rule, but edits stay line-neutral).

6. **Evidence (replaces red-first, C12).** Base evidence is captured and committed BEFORE any source edit. Proof
   scripts are copied from the 3a-3c scratch/evidence folders into
   `/home/matt/Development/helio/.concertino/scratch/HEL-1968/` and adapted there (originals untouched; any hardcoded
   worktree `ROOT` repointed). Outputs are committed as `.txt` under
   `openspec/changes/split-shared-app-theme-files/evidence/`. Base-side files are read with `git show 8774fe15e:<path>`
   or from a `git worktree add --detach` checkout under scratch, removed when done.
   - (a) **jest title inventory.** Full frontend suite `--ci --json` (3 workers, `nice -n 19`) at base and head, each
     entry reduced to `ancestorTitles > title | status`. Multisets equal (`evidence/jest-titles-compare.txt`), totals
     per status equal, head count >= base count; equal per ORIGINAL file via `split-map.txt`. Base fully green. Any
     guard generating titles per file has its computed added/removed set declared BEFORE the head run; any added
     StrictMode guard test (D6e4) is declared with its titles; the compare fails on anything else.
   - (b) **Declaration-level parity for the 11 test files** (3b's `parity-d4a.cjs`, as 3c used it): flatten base and
     head (original plus parts plus helpers) to leaf statements keyed by enclosing header text and compare multisets;
     setup leaves duplicated across parts count once if byte-identical; test leaves never deduplicated; `expect(`
     counts per original equal; delegating `jest.mock` statements match their base factory per 3c D6(b)'s exact rule;
     per-part per-scope setup subsequence check with listed omissions. Red arms (1)-(5), (6i)-(6iii) as in 3c.
   - (c) **Export surface.** For each of the 6 source modules, the TypeScript checker's export list of the original
     path (name, value or type-only) and `typeToString` of each export's type equal at base and head
     (`evidence/exports-compare.txt`); every non-test importer listed; importer files changed: zero.
   - (d) **Gates.** `npm run typecheck`, `npm run lint` (zero warnings), `npm run format:check`, full frontend jest,
     `npm run build`, every root `npm run check:*` the pre-commit hook runs (including `check-tokens`), all green at
     head.
   - (e) **Runtime identity** (scratch probe, scratch jest config with `rootDir` = the worktree's `frontend/`, nothing
     written into the worktree), at base before any edit and at head, outputs equal: `Object.keys` of every source
     module SORTED; `appearance.ts` exported constants serialised and every exported function applied to a fixed input
     set (several hex colours incl. malformed, both themes, edge transparencies), `applyAccentTokens` observed via the
     resulting `document.documentElement.style` text; `MODULE_STATE_NOT_USER_DATA` deep-serialised in order;
     `DataGrid.tsx`'s exported constants and `computePinnedOffsets`/`formatCell` on fixed inputs.
   - (e2) **Source-module parity.** Pure-function/data class: multiset of top-level declarations (and, for the data
     module, the ordered entry list) across facade plus siblings equals base apart from listed differences. Component
     class: every moved body byte-identical apart from listed plumbing; the sequence of React hook calls per component
     equal at base and head (head expands each K2 call into its body; K3 contributes none, checked).
   - (e3) **Rendered-DOM identity.** A scratch setup file appended to the scratch config's `setupFilesAfterEnv` AFTER
     `<rootDir>/src/test/jest.setup.ts` registers an `afterEach` recording `document.body.innerHTML` before RTL's
     auto-cleanup (registered before any test file imports `@testing-library/react`; the executor verifies the order
     and that captures are NON-EMPTY, failing the probe on an all-empty run). Key: (original file via `split-map.txt`,
     ancestor titles, title, occurrence). Test-file set fixed ONCE at base: every file `jest --findRelatedTests
     --listTests` lists for the 4 component modules (`DataGrid.tsx`, `SidebarItemList.tsx`, `App.tsx`,
     `MobileNavSheet.tsx`; CSS is a styleMock in jest, so stylesheets add nothing here), saved to
     `evidence/dom-files-base.txt`; head covers exactly that set mapped through `split-map.txt`. Base run twice;
     nondeterministic captures listed and excluded (count reported); every remaining capture equal at head.
     Non-vacuity: non-empty deterministic capture counts reported, at least one from each component's own test file(s);
     red once by changing one class name inside a K3 subcomponent (or a K2-returned value) in a scratch copy.
   - (e4) **StrictMode identity (new vs 3c).** (i) The same probe as (e3) re-run with RTL `configure({ reactStrictMode:
     true })` set in the scratch setup file, base twice and head, over the same file set: tests failing under StrictMode
     at base are listed (pre-existing render-count assertions) and must fail identically at head (same titles, no new
     failures); deterministic captures equal. (ii) A static audit (`evidence/strictmode-audit.txt`, AST-based, not grep)
     of every K2 range and K3 element per D2. (iii) For `MobileNavSheet` (HEL-787 interlock) and any component where
     the audit finds a render-time side effect, a committed StrictMode guard test (pattern:
     `features/dashboards/ui/DashboardList.strictMode.test.tsx`) that renders the component in `<React.StrictMode>`
     and asserts behaviour sensitive to the interlock (open, drag-dismiss threshold, focus trap wrap, session flag
     lifecycle), shown GREEN at base (copied in) and at head, and RED on a scratch mutation that reorders two effects or
     moves a shared ref into a separate hook instance. Its titles are declared in (a). A red run of the mutation is
     committed as `.txt`.
   - (f) **CSS identity** per D3 (concatenation, parser parity, built CSS + asset list, `evidence/css-build-compare.txt`;
     build at base before any edit and at head, hash-stripped). Any difference stops the work. Plus R2 walk-output
     identity (`check-tokens.mjs` report at base and head) and the R1/R2/path-keyed red proofs (D3).
   - (g) **Visual spot-check, both themes, against the RUNNING app** (lane DB `helio_hel1968`, `start-servers.sh`
     with `DATABASE_URL` exported in the same command, ports 7400/10307), by a scratch Playwright script (not the
     shared MCP browser): app shell and desktop sidebar (item list, headings, badges), the phone nav sheet at 390x844
     (open, drag partway, create action), a dashboard, a data grid (a dataset source's rows and a table panel or
     preview grid: sorting, pinned columns, resize handle, pager, filter row), settings (theme, accent colour,
     density/type style), light and dark. Run once at base (before any source edit, data kept in the lane DB) and once
     at head against the same data; pixel-compared (differences explained or the work stops). Screenshots and notes in
     scratch; the evaluator repeats the comparison.
   - (h) **e2e covering the touched code.** Selected by spec body AND `e2e/support/` helpers (a spec is selected when it
     or any support module it imports, transitively, references a touched component, its class names/test ids/aria
     labels, a split stylesheet's path or tokens it parses, or the theme/appearance behaviour), exact derivation and
     list in `evidence/e2e-selection.txt`; the mobile nav sheet specs (`hel1668-phone-sheet*`, and any spec referencing
     `mobile-nav`/the sheet's selectors) are always included. Playwright 2 workers total, lane DB exported in the same
     command, backend restarted keyless first if insight/ask specs are selected. Failures compared by title with C11;
     an unlisted failure is investigated, never retried into green silently. CI runs the full suite.

7. **Line counts and order of work.** `evidence/line-counts-before.txt` / `-after.txt` (every tracked file in
   `shared/`, `app/`, `theme/`, plus touched guards/readers) and the PR body's before/after table. Work in committed
   groups, in this order (base evidence; source modules; stylesheets + every R1 repoint, including the three split
   test files while still unsplit; tests in batches; citations) so D6(b)'s base side is 8774fe15e for eight test files
   and the stylesheet commit for `DataGrid.test.tsx`, `focusRingTokenGuard.css.test.ts` and
   `tokenContrastGuard.css.test.ts` (D3 collision rule), and so a resumed executor
   continues from the last commit. The pre-commit hook runs on every commit (never `-n`).

## Risks / Trade-offs

- [A component extraction changes render output, hook order, effect timing or `useId` values] -> D2 K1-K3 limits,
  D6(e2) hook sequence, D6(e3)/(e4) DOM identity with and without StrictMode, D6(g)/(h).
- [A render-time side effect breaks only under StrictMode (3c's regression)] -> D2 K3 ban, D6(e4) audit + StrictMode
  DOM probe + committed guard test with a red mutation.
- [MobileNavSheet interlock drift (HEL-773's two defects)] -> D2 MobileNavSheet ruling (contiguous K2 only, shared
  state declared where it was), interlock map, StrictMode guard, mobile nav e2e.
- [A stylesheet reader silently reads an import-only entry and passes on empty text, or a path-keyed exclusion silently
  changes a walk's scope] -> D3 measured reader inventory (R1 repoint / R2 walk / R3 comment-only), path-keyed
  re-pins, each with a red proof; C8 bounds the one permitted test-body edit and D6(b) checks it.
- [e2e selection by "theme/appearance behaviour" covers a large share of the suite] -> expected; budget Playwright
  time under the 2-worker cap, run in batches that each fit the Bash timeout.
- [CSS cascade or guard coverage changes] -> D3 cut rule, guard partition and re-pins with red proofs, D6(f).
- [A split test part loses a mock or hook and passes for the wrong reason] -> D4/D4a, D6(b), mock-delegation red arms.
- [Hidden cross-describe dependence] -> D4 leakage rule.
- [Scale: 20 files incl. a 2078-line test and a 1303-line component] -> committed groups (D7); if review or gating
  cannot fit one run, the executor escalates with a proposed split rather than shipping a partial PR.
